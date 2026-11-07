# 夜间巡检日志（OPS_LOG · 每轮追加）
2026-10-30 00:45 总控: freeMB=9188 cpu=18% 温度=N/A(Acpi不支持时跳过) 混沌进行中=n 动作=无（资源充裕）
2026-10-30 00:29 部署: 服务器侧 MemoryMax=600M 硬隔离 + 2G swapfile（/swapfile-chaos，拆机时删除）；本机防休眠 standby-timeout 0x3840→0（永不）
2026-10-30 01:22 轮次agent: freeMB=19502 cpu=27% 温度=N/A 混沌进行中=n 动作=无（资源充裕）
2026-10-30 01:52 轮次agent: freeMB=19491 cpu=10% 温度=N/A 混沌进行中=n 动作=无（资源充裕）
2026-10-30 02:20 轮次agent: freeMB=19143 cpu=13% 温度=N/A 混沌进行中=n 动作=无（资源充裕）
2026-10-30 02:49 轮次agent: freeMB=19087 cpu=9% 温度=N/A 混沌进行中=n 动作=无（资源充裕）
2026-10-30 03:19 轮次agent: freeMB=18997 cpu=8% 温度=N/A 混沌进行中=n 动作=无（资源充裕）
2026-10-30 03:49 轮次agent: freeMB=19022 cpu=11% 温度=N/A 混沌进行中=n 动作=无（资源充裕）
2026-10-30 04:19 轮次agent: freeMB=18911 cpu=10% 温度=N/A 混沌进行中=n 动作=无（资源充裕）
2026-10-30 04:50 轮次agent: freeMB=18911 cpu=10% 温度=N/A 混沌进行中=n 动作=无（资源充裕）
2026-10-30 05:19 轮次agent: freeMB=18924 cpu=11% 温度=N/A 混沌进行中=n 动作=无（资源充裕）
2026-10-30 05:49 轮次agent: freeMB=18910 cpu=8% 温度=N/A 混沌进行中=n 动作=无（资源充裕）
2026-10-30 06:19 轮次agent: freeMB=18860 cpu=11% 温度=N/A 混沌进行中=n 动作=无（资源充裕）
2026-10-30 07:18 轮次agent: freeMB=18860 cpu=11% 温度=N/A 混沌进行中=n 动作=无；事件: SSH新连接停摆(06:38起)，已杀挂死scp+打超时补丁，隧道HTTP正常
2026-10-30 07:20 轮次agent: R14跳过(DB通道停摆)+round.sh mysql预检补超时；隧道HTTP正常；SSH新连接仍停摆
2026-10-30 07:31 轮次agent: R15跳过(DB通道停摆持续~55min, exit7快速失败)；HTTP正常
2026-10-30 08:02 轮次agent: R16跳过(DB停摆持续)；开始产出终报告
2026-10-30 08:05 轮次agent: 终报告已产出 docs/testing/2026书院杯排球赛-夜间混沌测试结论-20261030.md；隔离实例与 scoring_chaos 按预案保留待用户确认拆机；定时自动化达到 maxRuns=14 自行终止
2026-10-30 08:31 [night-r17] 误点火（自动化超出 maxRuns 仍触发）→ NIGHT_STOP 生效，exit 5，零负载。终报告已于 08:05 产出，夜间任务已收官。

# 停摆事后处置记录（2026-10-30 上午，SSH 恢复后）

- **根因实锤：服务器内存活锁（非安全策略/网络）**。证据链：盒子 2GiB 规格（可用 ~1.6G），昨夜叠加 prod JVM（-Xmx1024m）+ 混沌 JVM（600M 上限）+ MySQL(scoring_chaos 增长) + nginx；上个 boot（6月4日起 147 天）journal 显示 06:38 起 sshd 新连接无任何日志（fork 饿死）→ 06:41/06:43 systemd watchdog 连杀 snapd → 07:53 的 prod java 事件延迟 16 分钟才被 journal 落盘 → 08:09 journald 自身重启计数达 48、snapd 达 50 进入 crash-loop → 08:09:31 全系统静默。内核 OOM-killer 记录为零 = 死于 swap 抖动活锁而非 OOM 击杀。既有连接（隧道 HTTP）全程存活，故混沌 QPS 正常而 OS 在旁边饿死。
- 11:07 用户控制台重启（普通重启不被响应后强制），11:08:49 SSH 恢复。
- 11:09 混沌实例 `systemctl disable --now scoring-chaos`（防开机自启再吃 600M；8082 已无监听）。
- **生产库守护补验：`scoring_mvp.CHAOS_%` 计数 = 0** ✅（终报告承诺的恢复后首查闭合）。
- **r13 后端日志补拉成功**（33MB，追加模式未截断）：停摆前（06:38 前）零 ERROR；停摆尾部 06:47:56~06:48:48 有 5 条 `CannotAcquireLockException`（`SELECT ... FOR UPDATE` 行锁 50s 等待超时）——内存活锁环境归因，非产品缺陷。
- prod 复核：nginx:443 / java:8080 监听正常，本地探测 HTTP 200（0.7s）。
- 本机防休眠还原：standby-timeout-ac = 0x3840（4 小时）。
- 待办（等用户确认）：DROP scoring_chaos 库与账号、删 /swapfile-chaos 与 /opt/scoring-chaos、移除临时 SSH key。

## 拆机完成（2026-10-30 中午，用户确认后执行）

- 拆除前留证：scoring_chaos 175 赛事（= 夜报 161 + 探针赛事，吻合）；scoring_mvp 35 赛事完好。
- `DROP DATABASE scoring_chaos` + 双账号已删；删除后库清单无 scoring_chaos，**scoring_mvp 复核 35 赛事 / CHAOS_% = 0** ✅。
- /swapfile-chaos、/opt/scoring-chaos、scoring-chaos.service 已删 + daemon-reload；残留检查零；无任何 swap（用户决定不加永久 swap）。
- 临时 SSH key（eunomia_release_20261030-000700）已从服务器 authorized_keys 与本机移除，复验该 key 登录被拒 ✅。
- 夜测产物按预案保留：outputs/chaos-2026/night-r01..r13、logs/scoring-chaos-backend-night-r01..r13.log（r13 为 33MB 补拉完整版）。
- **拆机闭环，夜测全链结束。**

## 后续加固：1G 永久 swap（2026-10-31 12:18，用户授权，依据 DigitalOcean Ubuntu 22.04 官方教程 + kernel.org sysctl/vm 文档）

- 预检：ext4（走 fallocate 路径）/ 无现存 swap / 磁盘余 30G / fstab 无残留 / 无重名。
- 创建链：`fallocate -l 1G /swapfile` → `chmod 600` → `mkswap`（UUID=73fd28ac）→ `swapon`，闸门1 ✅（1G 激活、USED 0B）。
- 持久化：fstab 备份至 `/etc/fstab.bak-20261031` 后追加 `/swapfile none swap sw 0 0`；闸门2 ✅（findmnt --verify: 0 parse errors, 0 errors, 1 warning[swapfile 已知良性提示]；并实测 `systemctl start swapfile.swap` 开机路径拉起成功——单元名是 `swapfile.swap` 而非 `dev-swapfile.swap`，普通文件源不带 dev- 前缀）。
- 调优：闸门3 首跑抓到 `/etc/sysctl.conf:1` 的 `vm.swappiness=0`（阿里云镜像模板默认值，为无 swap 场景设计）覆盖了 sysctl.d 的新值——已注释该行（保留原文与日期注记），`/etc/sysctl.d/99-swap.conf` 为唯一定义处，**最终生效 vm.swappiness = 10**（DO 建议：通用服务器 10；kernel 文档：0=水位线以下才换出，>100 仅适合 zram）。
- 未动：vfs_cache_pressure（kernel 文档默认即公平水位）、MySQL、任何服务。终态：Mem 1608M（available ~470M）+ Swap 1023M，prod 全程无感。
- 访问凭据：新专用 key `eunomia_ops_20261031`（ed25519，私钥仅存本机）任务完成后已按用户指示移除（服务器 authorized_keys + 本机私钥，复验登录被拒）。
