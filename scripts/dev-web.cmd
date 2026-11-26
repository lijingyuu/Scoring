@echo off
setlocal
title dev-web launcher

REM ============================================================
REM Local preview launcher: backend (MySQL) + admin-web (Vite)
REM (keep this file ASCII-only: cmd.exe parses batch files in the
REM  ANSI codepage, UTF-8 Chinese text here breaks line parsing)
REM
REM Usage:
REM   scripts\dev-web.cmd
REM
REM Opens two console windows:
REM   [win1] scoring-backend    http://127.0.0.1:8080  (backend\local-env.ps1)
REM   [win2] scoring-admin-web  http://localhost:5173  (/api proxied to :8080)
REM
REM Both are normal long-running processes: stop with Ctrl+C or by
REM closing the window. If a service is already up on its port the
REM launcher skips starting it, so it is safe to rerun.
REM ============================================================

set "ROOT=%~dp0.."

if not exist "%ROOT%\backend\local-env.ps1" (
  echo [dev-web] Missing backend\local-env.ps1
  echo [dev-web] Copy backend\local-env.example.ps1 to backend\local-env.ps1
  echo [dev-web] and fill in your real MySQL / JWT / WeChat values.
  echo.
  pause
  exit /b 1
)

if not exist "%ROOT%\web\admin-web\node_modules" (
  echo [dev-web] node_modules not found, running npm install in web\admin-web ...
  pushd "%ROOT%\web\admin-web"
  call npm install
  popd
)

echo [dev-web] Checking backend on :8080 ...
curl -s -o nul -m 2 http://127.0.0.1:8080/api/v1/tournaments
if errorlevel 1 (
  echo [dev-web] Starting backend in a new window ...
  start "scoring-backend" cmd /k "cd /d %ROOT%\backend&& powershell -NoProfile -ExecutionPolicy Bypass -File start-local.ps1"
) else (
  echo [dev-web] Backend already running, skip.
)

echo [dev-web] Waiting for backend :8080 (max ~90s) ...
set /a TRIES=0
:wait_backend
set /a TRIES+=1
if not errorlevel 1 goto backend_ready
if %TRIES% GEQ 45 (
  echo [dev-web] WARNING: backend not ready after ~90s.
  echo [dev-web] Check the scoring-backend window for the Flyway / MySQL error.
  goto frontend
)
ping -n 3 127.0.0.1 >nul
goto wait_backend

:backend_ready
echo [dev-web] Backend is ready.

:frontend
echo [dev-web] Checking admin-web on :5173 ...
curl -s -o nul -m 2 http://127.0.0.1:5173
if errorlevel 1 (
  echo [dev-web] Starting admin-web in a new window ...
  start "scoring-admin-web" cmd /k "cd /d %ROOT%\web\admin-web&& set VITE_API_TARGET=http://127.0.0.1:8080&& npm run dev"
) else (
  echo [dev-web] admin-web already running, skip.
)

echo [dev-web] Waiting for admin-web :5173 (max ~30s) ...
set /a TRIES=0
:wait_frontend
set /a TRIES+=1
curl -s -o nul -m 2 http://127.0.0.1:5173
if not errorlevel 1 goto frontend_ready
if %TRIES% GEQ 15 goto frontend_timeout
ping -n 3 127.0.0.1 >nul
goto wait_frontend

:frontend_timeout
echo [dev-web] WARNING: admin-web not ready after ~30s.
goto summary

:frontend_ready
start "" http://localhost:5173

:summary
echo.
echo ===== Started =====
echo   [win1] scoring-backend    backend  :8080
echo   [win2] scoring-admin-web  admin-web :5173
echo.
echo   AI import pages:
echo     http://localhost:5173/ai-import
echo     http://localhost:5173/ai-import/drafts/{id}
echo.
echo ===== Notes =====
echo   - admin-web /api requests are proxied to the local backend :8080
echo     (set VITE_API_TARGET to override, then restart the window)
echo   - Data comes from local MySQL (backend\local-env.ps1); the first
echo     visit needs a login, register a local account on /login if needed
echo   - Database migrations run on backend start (Flyway)
echo.
pause
