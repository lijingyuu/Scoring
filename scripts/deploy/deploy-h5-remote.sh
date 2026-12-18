#!/usr/bin/env bash
# Remote side of deploy-h5.ps1. Runs on the production host as root.
# Usage: deploy-h5-remote.sh <domain> <server-ip> <upload-dir> <release-root> <nginx-site-name>
#
# Behaviour:
#   - copies the uploaded H5 bundle into <release-root>/releases/<STAMP> and flips <release-root>/current
#   - writes the nginx site config: HTTPS-aware (80 -> 301 -> 443) when a certificate already exists,
#     HTTP-only on the very first deploy (certbot then adds TLS and the redirect)
#   - nginx -t gates the reload; on failure the previous config is restored (or the new one removed)
#   - certbot runs only when /etc/letsencrypt/live/<domain> is missing
set -euo pipefail

DOMAIN="$1"
SERVER_IP="$2"
UPLOAD_DIR="$3"
RELEASE_ROOT="$4"
NGINX_NAME="$5"

STAMP="$(date +%Y%m%d-%H%M%S)"
RELEASE_DIR="${RELEASE_ROOT}/releases/${STAMP}"
CURRENT_LINK="${RELEASE_ROOT}/current"
NGINX_CONF="/etc/nginx/sites-available/${NGINX_NAME}"
NGINX_ENABLED="/etc/nginx/sites-enabled/${NGINX_NAME}"
CERT_DIR="/etc/letsencrypt/live/${DOMAIN}"

if [[ ! -f "${UPLOAD_DIR}/index.html" ]]; then
  echo "Missing uploaded H5 dist at ${UPLOAD_DIR}"
  exit 1
fi

# Authoritative DNS check from the host itself: certbot and first visit both depend on it.
WEB_IP="$(getent hosts "${DOMAIN}" | awk '{print $1}' | head -n1)"
if [[ "${WEB_IP}" != "${SERVER_IP}" ]]; then
  echo "DNS for ${DOMAIN} not ready (resolved: ${WEB_IP}); expected A record -> ${SERVER_IP}"
  exit 1
fi

mkdir -p "${RELEASE_DIR}"
cp -a "${UPLOAD_DIR}/." "${RELEASE_DIR}/"
chmod -R a+rX "${RELEASE_DIR}"
ln -sfn "${RELEASE_DIR}" "${CURRENT_LINK}"

# Shared server body (document root + SPA + /api/ reverse proxy). __ROOT__ is substituted below.
LOCATIONS="$(cat <<'LOC'
    root __ROOT__;
    index index.html;

    # avatar/file upload headroom (backend multipart limit is lower)
    client_max_body_size 20m;

    location ^~ /api/v1/tournament-import { return 404; }
    location /api/ {
        proxy_pass http://127.0.0.1:8080/api/;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        # Same-origin by design: drop the browser Origin header. Behind nginx the backend
        # sees scheme=http, so Spring MVC would treat the proxied POST as cross-origin and
        # answer 403 "Invalid CORS request" unless the origin is whitelisted.
        proxy_set_header Origin "";
        # AI import polling / large downloads need a long read window
        proxy_read_timeout 180s;
    }

    # hashed build assets: cache forever
    location /assets/ {
        add_header Cache-Control "public, max-age=31536000, immutable";
        try_files $uri =404;
    }

    # index.html and un-hashed static/ (audio/fonts): always revalidate
    location = /index.html {
        add_header Cache-Control "no-cache";
    }

    location /static/ {
        add_header Cache-Control "no-cache";
        try_files $uri =404;
    }

    # SPA history fallback
    location / {
        try_files $uri $uri/ /index.html;
    }
LOC
)"
LOCATIONS="${LOCATIONS//__ROOT__/${CURRENT_LINK}}"

HAD_CONF=0
if [[ -f "${NGINX_CONF}" ]]; then
  HAD_CONF=1
  cp -a "${NGINX_CONF}" "${NGINX_CONF}.bak-h5"
fi

if [[ -d "${CERT_DIR}" ]]; then
  # Routine deploy: certificate already issued. Serve TLS directly and redirect plain HTTP.
  {
    cat <<HDR
server {
    listen 80;
    server_name ${DOMAIN};
    return 301 https://\$host\$request_uri;
}

server {
    listen 443 ssl;
    server_name ${DOMAIN};
    ssl_certificate ${CERT_DIR}/fullchain.pem;
    ssl_certificate_key ${CERT_DIR}/privkey.pem;
    ssl_protocols TLSv1.2 TLSv1.3;
    ssl_prefer_server_ciphers off;
    ssl_session_cache shared:SSL:10m;
HDR
    printf '%s\n' "${LOCATIONS}"
    echo "}"
  } > "${NGINX_CONF}"
else
  # First deploy: HTTP only; certbot below adds the HTTPS server block and the redirect.
  {
    cat <<HDR
server {
    listen 80;
    server_name ${DOMAIN};
HDR
    printf '%s\n' "${LOCATIONS}"
    echo "}"
  } > "${NGINX_CONF}"
fi

ln -sfn "${NGINX_CONF}" "${NGINX_ENABLED}"
if ! nginx -t; then
  if [[ ${HAD_CONF} -eq 1 ]]; then
    cp -a "${NGINX_CONF}.bak-h5" "${NGINX_CONF}"
  else
    rm -f "${NGINX_CONF}" "${NGINX_ENABLED}"
  fi
  nginx -t
  echo "nginx -t failed; previous nginx state restored. Release files kept at ${RELEASE_DIR} but NOT activated."
  exit 1
fi
rm -f "${NGINX_CONF}.bak-h5"
systemctl reload nginx

# Issue the certificate only on first setup; routine deploys must not re-run certbot.
if [[ ! -d "${CERT_DIR}" ]]; then
  certbot --nginx -d "${DOMAIN}" --redirect --non-interactive --agree-tos
  systemctl reload nginx
fi

# Post-deploy probes are warnings, not failures: the release is already live at this point.
# The POST probe sends an Origin header on purpose: browsers do that on every POST, and a missing
# proxy_set_header Origin "" would make Spring answer 403 "Invalid CORS request" (2026-12-09 incident).
# Retry: a request fired right after "systemctl reload nginx" can still land on an old worker.
origin_probe_ok=0
for attempt in 1 2 3; do
  if curl -fsS --max-time 15 -X POST -H "Origin: https://${DOMAIN}" "https://${DOMAIN}/api/v1/auth/pc/qr-code" -o /dev/null; then
    origin_probe_ok=1
    break
  fi
  sleep 2
done
if [[ ${origin_probe_ok} -ne 1 ]]; then
  echo "WARN: same-origin POST with Origin header was rejected (expect 403 Invalid CORS request if proxy_set_header Origin is missing)."
fi
if ! curl -fsS --max-time 15 "https://${DOMAIN}/" -o /dev/null; then
  echo "WARN: https://${DOMAIN}/ did not answer within 15s; check 'nginx -t', certbot logs and DNS propagation."
fi
if ! curl -fsS --max-time 15 "https://${DOMAIN}/api/v1/tournaments" -o /dev/null; then
  echo "WARN: https://${DOMAIN}/api/v1/tournaments did not answer within 15s; check the backend service."
fi

echo "Release: ${RELEASE_DIR}"
echo "Site: https://${DOMAIN}/"
rm -rf "${UPLOAD_DIR}"
rm -f "$0"
