export SPRING_PROFILES_ACTIVE=prod
export SERVER_PORT=8080
export LOG_DIR=/opt/scoring/logs

export DB_URL='jdbc:mysql://127.0.0.1:3306/scoring_mvp?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai'
export DB_USERNAME='scoring_app'
export DB_PASSWORD='change-this-password'

export JWT_SECRET='change-this-long-random-secret'
export JWT_EXPIRE_SECONDS='2592000'
# 注意：真实 AppID 属公开信息（随小程序客户端分发），但模板请保持占位符；
# 真实值见 frontend/src/manifest.json。
export WECHAT_APP_ID='change-this-appid'
export WECHAT_APP_SECRET='change-this-wechat-secret'
export UPLOAD_DIR='/opt/scoring/uploads'
export UPLOAD_PUBLIC_BASE_URL='https://api.eunomia.cc'

# 经过 nginx 反代时源 IP 是 127.0.0.1，需要信任代理头才能按真实 IP 限流；
 # 置 true 前必须确认：nginx 已用 `proxy_set_header X-Real-IP $remote_addr` 覆盖该头
 # （本仓 scripts/deploy/nginx 模板已配），后端 ClientIpResolver 只采信 X-Real-IP、不读 XFF 首段。
 # 2026-10 安全批次起必须为 true：登录失败锁按「username+clientIp」复合维度，取不到真实 IP 时
 # 复合 key 退化为全员同 IP（等同纯账号锁，可被用于账号 DoS），限流也会退化为共桶。
 export TRUST_PROXY_HEADERS='true'
 export CORS_ALLOWED_ORIGIN_1='https://eunomia.cc'
 export CORS_ALLOWED_ORIGIN_2='https://www.eunomia.cc'
 export RATE_LIMIT_ENABLED='true'
 export LOGIN_LIMIT_PER_MINUTE='20'
 export WRITE_LIMIT_PER_MINUTE='60'
 # PC 扫码轮询 GET /auth/pc/status 限流（前端 1.5s 轮询 = 40 次/分）
 export PC_STATUS_TICKET_LIMIT_PER_MINUTE='60'
 export PC_STATUS_IP_LIMIT_PER_MINUTE='240'

# ---- AI 建赛导入文件目录（P0）：不设则落在 current release 目录内，切 release 后历史文件漂移 ----
export IMPORT_STORAGE_DIR='/opt/scoring/data/import'

# ---- 运维后台 /ops（V36）：独立密钥 ≥32 位且不得与 JWT_SECRET 相同；prod 缺失或不合格拒绝启动 ----
export OPS_JWT_SECRET='change-this-to-another-long-random-secret'
# 首个管理员引导：仅当 ops_admin 表为空时创建；登录并改密后把下面两行删掉
export OPS_INIT_USERNAME='owner'
export OPS_INIT_PASSWORD='change-this-initial-password'
# 删除赛事快照目录（回收站）
export OPS_SNAPSHOT_DIR='/opt/scoring/backups/ops-snapshots'
