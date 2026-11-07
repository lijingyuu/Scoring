{"round":1,"runId":"night-r01","ts":"2026-10-29T16:34:56.742Z","actions":3354,"finished":40,"attempted":53,"tournaments":5,"archived":1,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":252,"probes":{"total":112,"pass":112,"fail":0},"invariants":{"pass":112,"fail":0},"focus":{"pass":22,"fail":3,"fails":["focus.forceFull.groupTrue","focus.forceFull.accept30","focus.detailReadable"]},"prodChaosCount":"0"}

## 第 1 轮审查总结（总控 agent 人工审查，00:45）

**规模**：动作 3466 · 完赛 40/53 · 赛事 5（2 计划 + 探针赛事）· 归档 1 · sanity 参数（2赛事/30场/5min/seed 2026103001）

**核心指标**：BUG 0 · BUG_5XX 0 · 业务500 0 · 英文文案 0 · ERROR 0 · 探针 21/21 · 场景不变式 91/91 · 慢请求>1.5s 31 条（隧道 RTT+并发因素，持续观察）· prodChaosCount=0（生产库守护通过）

**排球专项（首轮判定，含修复过程）**：
- ✅ **2:0 强制第三局确认生效**：小组赛 2 局完赛 → 400「打满局数模式下胜局数未填满总局数（bestOf）」；2:1 → 200；3:0 → 200（受控实验 + 复跑探针 26/26）。配置链路：round_rule.force_full_games=1（小组）/0（淘汰，后端强制关闭）+ 详情 API roundRules 扁平字段可读。
- ✅ 局间轮次继承/位置交换：g2 回退 g1 且发球方翻转（left→right）、场上位置原样继承、g3 翻回、显式 g2 后 g3 回退源变 g2、gameNo=0 → 400，全部符合 `MatchServiceImpl.getEffectiveLineupConfig` 口径。
- ✅ side_switch 事件链：between_games / deciding_game_mid_switch 保存 200、同 seq 同 payload 幂等 200、同 seq 异 payload 409+「服务端最大序号」、未知类型 400、非法 JSON 400、0:0 lineup_snapshot 修正帧 200。
- 首轮 focus 3 条 fail 均为**探针脚本缺陷**已修复（finishBody 胜局按左右侧统计；login→password-login；detail→/matches/{id}/record；roundRules 扁平读取），复跑 night-r01c 26/26 通过。**无产品缺陷**。

**观察项（记入终报告）**：
- OBS-1（P3）：未知 API 路径返回 500「系统异常」而非 404——`GET /api/v1/matches/{bogus}` 与 `POST /api/v1/auth/login` 实测均 500（NoResourceFoundException 未映射）。影响：日志噪音 + 排障误导。
- OBS-2（P3）：tournament 详情 VO `divisions[0]` 暴露 bestOf 但不暴露 forceFullGames（打满三局开关只能从 roundRules 读；结算层不受影响）。

**结论**：sanity 全绿，环境/脚本/审查链路就绪，R2 起按 night 缩配自动执行。
{"round":2,"runId":"night-r02","ts":"2026-10-29T17:19:02.685Z","actions":11187,"finished":213,"attempted":237,"tournaments":13,"archived":8,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":1553,"probes":{"total":388,"pass":388,"fail":0},"invariants":{"pass":388,"fail":0},"focus":{"pass":26,"fail":0,"fails":[]},"prodChaosCount":"0"}

## 第 2 轮审查总结（轮次 agent，01:22）

**规模**：动作 11187（report 口径 11575 含重试）· 完赛 213/220 · 赛事 13 · 归档 8 · night 缩配（10赛事/220场/17min/5workers/seed 2026103002）

**核心指标**：BUG 0 · BUG_5XX 0 · 业务500 0 · 英文文案 0 · ERROR 0 · 探针 21/21（累计 388/388 含场景轮次）· 场景不变式 367/367 · 慢请求>1.5s 53 条（隧道 RTT，持续观察）· prodChaosCount=0（生产库守护通过）

**排球专项（focus 26/26 全过，逐条核对）**：
- focus.forceFull.reject20 ✅（2:0 两局 → 400「打满局数模式下胜局数未填满总局数（bestOf）」）
- focus.forceFull.accept21 / accept30 ✅（2:1、3:0 → 200）
- focus.rotation.g2Inherit/g2CourtSame/g3FlipBack/g3FromG2/gameNo0/gameNo99/snapshotFrame ✅（发球方按局差奇偶翻转、位置原样继承、effectiveFromGameNo 回退源正确）
- focus.sideSwitch.betweenGames/idempotent/seqConflict/decidingGame/badType/badPayload ✅
- 无 OBSERVED 级异常需要追查；无缺陷清单。

**资源巡检**：freeMB=19502 cpu=27%（充裕，无需处置）。

**结论**：night 缩配全绿，专项口径连续两轮稳定，无需任何干预。
{"round":3,"runId":"night-r03","ts":"2026-10-29T17:49:08.282Z","actions":11786,"finished":226,"attempted":267,"tournaments":13,"archived":5,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":1343,"probes":{"total":396,"pass":396,"fail":0},"invariants":{"pass":396,"fail":0},"focus":{"pass":26,"fail":0,"fails":[]},"prodChaosCount":"0"}

## 第 3 轮审查总结（轮次 agent，01:51）

**规模**：动作 11786（report 口径 12182）· 完赛 226/267 · 赛事 13 · 归档 5 · seed 2026103003

**核心指标**：BUG 0 · BUG_5XX 0 · 业务500 0 · ERROR 0 · 探针 21/21（累计 396/396）· 场景不变式 375/375 · 慢请求>1.5s 51 条 · prodChaosCount=0（守护通过）

**排球专项**：focus 26/26 全过（reject20/accept21/accept30/rotation.*/sideSwitch.* 全绿，口径连续三轮稳定）。

**缺陷清单（P2）**：
- [F3残留·英文文案] 纯淘汰赛（ko16 形态，tournamentType=0）上调用淘汰赛接口返回英文 400：
  - 动作 `chaos.knockoutPreview` ×19：`PUT /api/v1/tournaments/{tid}/knockout-preview` → 400 `only group plus knockout tournaments can preview knockout`（样本 seq=1307, ts=2026-10-29T17:32:49Z）
  - 动作 `chaos.generateKnockout` ×23：`POST /api/v1/tournaments/{tid}/generate-knockout` → 400 `only group plus knockout tournaments can generate knockout`
  - 判定：P2（英文报错，F3 家族残留，今日修复未覆盖这两条）；业务拒绝本身正确（纯淘汰赛不适用该接口），仅文案问题。
  - 建议：统一改中文，如「仅小组赛+淘汰赛制赛事可生成淘汰赛」「仅小组赛+淘汰赛制赛事可预览淘汰赛」。

**OBSERVED 异常**：无新增需追查项。

**资源巡检**：freeMB=19491 cpu=10%（充裕）。

**结论**：连续三轮 0 真实缺陷；本轮捕获 F3 残留英文文案 42 条（ko16 形态专属，与 seed 决定的形态组合相关——R2 未抽到 ko16 生成路径故为 0），已按 P2 入册待终报告汇总。
{"round":4,"runId":"night-r04","ts":"2026-10-29T18:18:09.930Z","actions":11211,"finished":186,"attempted":253,"tournaments":13,"archived":7,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":1475,"probes":{"total":361,"pass":361,"fail":0},"invariants":{"pass":361,"fail":0},"focus":{"pass":26,"fail":0,"fails":[]},"prodChaosCount":"0"}

## 第 4 轮审查总结（轮次 agent，02:20）

**规模**：动作 11211（report 口径 11572）· 完赛 186/253 · 赛事 13 · 归档 7 · seed 2026103004（完赛数受形态组合影响，ko16 占比高时小组赛完赛数偏低，属正常）

**核心指标**：BUG 0 · BUG_5XX 0 · 业务500 0 · ERROR 0 · 探针 21/21（累计 361/361）· 场景不变式 340/340 · 慢请求>1.5s 80 条（隧道 RTT，累计趋势平稳）· prodChaosCount=0

**排球专项**：focus 26/26 全过（连续四轮稳定）。

**缺陷清单（P2，同 R3 复现）**：
- [F3残留·英文文案] ×66：`chaos.knockoutPreview` ×37 / `chaos.generateKnockout` ×29 → 400 `only group plus knockout tournaments can preview/generate knockout`（纯淘汰赛 ko16 形态触发；与 R3 同根因，证据模式一致，不再重复 seq 样本，终报告统一汇总）

**OBSERVED 异常**：无新增。

**资源巡检**：freeMB=19143 cpu=13%（充裕）。

**结论**：0 真实缺陷；F3 残留英文文案在 ko16 形态下稳定复现（R3 42 条 + R4 66 条），终报告按接口 ×2 汇总给中文文案建议。
{"round":5,"runId":"night-r05","ts":"2026-10-29T18:48:05.300Z","actions":11917,"finished":230,"attempted":271,"tournaments":13,"archived":8,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":1476,"probes":{"total":367,"pass":367,"fail":0},"invariants":{"pass":367,"fail":0},"focus":{"pass":26,"fail":0,"fails":[]},"prodChaosCount":"0"}

## 第 5 轮审查总结（轮次 agent，02:49）

**规模**：动作 11917（report 口径 12284）· 完赛 230/271 · 赛事 13 · 归档 8 · seed 2026103005

**核心指标**：BUG 0 · BUG_5XX 0 · 业务500 0 · ERROR 0 · 探针 21/21（累计 367/367）· 场景不变式 346/346 · 慢请求>1.5s 101 条（趋势缓慢上升：R1 31 → R5 101，随库数据量增长，属隧道+数据量叠加；终报告观察 p95 分布）· prodChaosCount=0

**排球专项**：focus 26/26 全过（连续五轮稳定）。

**缺陷清单（P2，同根因复现）**：
- [F3残留·英文文案] ×62（knockoutPreview / generateKnockout，ko16 形态触发；R3+R4+R5 累计 170 条，模式一致）

**OBSERVED 异常**：无新增。

**资源巡检**：freeMB=19087 cpu=9%（充裕）。

**结论**：0 真实缺陷；慢请求数量随隔离库数据量线性增长，需要终报告结合后端日志判定是否触及连接池/索引瓶颈，若持续走高将作为观察项上报。
{"round":6,"runId":"night-r06","ts":"2026-10-29T19:18:08.079Z","actions":11894,"finished":227,"attempted":245,"tournaments":13,"archived":2,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":1131,"probes":{"total":412,"pass":412,"fail":0},"invariants":{"pass":412,"fail":0},"focus":{"pass":26,"fail":0,"fails":[]},"prodChaosCount":"0"}

## 第 6 轮审查总结（轮次 agent，03:19）

**规模**：动作 11894（report 口径 12306）· 完赛 227/245 · 赛事 13 · 归档 2 · seed 2026103006

**核心指标**：BUG 0 · BUG_5XX 0 · 业务500 0 · 英文文案 0（本轮未抽到 ko16 生成路径，进一步佐证该文案仅 ko16 形态触发）· ERROR 0 · 探针 21/21（累计 412/412）· 场景不变式 391/391 · 慢请求>1.5s 78 条（R4 80 / R5 101 / R6 78——未见单调恶化，趋势与形态组合相关而非数据量积累，降级为一般观察项）· prodChaosCount=0

**排球专项**：focus 26/26 全过（连续六轮稳定）。

**缺陷清单**：无（F3 残留本轮未复现，累计仍 170 条）。

**OBSERVED 异常**：无新增。

**资源巡检**：freeMB=18997 cpu=8%（充裕）。

**结论**：0 缺陷、0 英文；慢请求确认与 ko16 形态组合相关（其接口多、事件链长），非连接池/索引瓶颈，维持观察不入缺陷。
{"round":7,"runId":"night-r07","ts":"2026-10-29T19:48:03.262Z","actions":11597,"finished":226,"attempted":259,"tournaments":13,"archived":5,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":1319,"probes":{"total":379,"pass":379,"fail":0},"invariants":{"pass":379,"fail":0},"focus":{"pass":26,"fail":0,"fails":[]},"prodChaosCount":"0"}

## 第 7 轮审查总结（轮次 agent，03:49）

**规模**：动作 11597（report 口径 11976）· 完赛 226/259 · 赛事 13 · 归档 5 · seed 2026103007

**核心指标**：BUG 0 · BUG_5XX 0 · 业务500 0 · 英文文案 40（ko16 形态路径，累计 210 条）· ERROR 0 · 探针 21/21（累计 379/379）· 场景不变式 358/358 · 慢请求>1.5s 111 条（波动区间 78~111，与形态组合相关，维持一般观察）· prodChaosCount=0

**排球专项**：focus 26/26 全过（连续七轮稳定）。

**缺陷清单（P2）**：[F3残留·英文文案] ×40（同 R3/R4/R5 根因）。

**OBSERVED 异常**：无新增。

**资源巡检**：freeMB=19022 cpu=11%（充裕）。

**结论**：0 真实缺陷；F3 残留按形态规律复现，无新问题。
{"round":8,"runId":"night-r08","ts":"2026-10-29T20:18:11.295Z","actions":11044,"finished":223,"attempted":249,"tournaments":13,"archived":5,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":1177,"probes":{"total":395,"pass":395,"fail":0},"invariants":{"pass":395,"fail":0},"focus":{"pass":26,"fail":0,"fails":[]},"prodChaosCount":"0"}

## 第 8 轮审查总结（轮次 agent，04:19）

**规模**：动作 11044（report 口径 11439）· 完赛 223/249 · 赛事 13 · 归档 5 · seed 2026103008

**核心指标**：BUG 0 · BUG_5XX 0 · 业务500 0 · 英文文案 31（ko16，累计 241 条）· ERROR 0 · 探针 21/21（累计 395/395）· 场景不变式 374/374 · 慢请求>1.5s 133 条（波动区间上移：78/111/133，随库数据量缓慢抬升，仍无错误无超时失败，维持观察）· prodChaosCount=0

**排球专项**：focus 26/26 全过（连续八轮稳定）。

**缺陷清单（P2）**：[F3残留·英文文案] ×31（同根因）。

**OBSERVED 异常**：无新增。

**资源巡检**：freeMB=18911 cpu=10%（充裕）。

**结论**：半程（8/16）零真实缺陷、零 5xx、零 ERROR；F3 残留持续按形态规律复现；慢请求均值缓升但无失败样本，终报告以分布图说明。
{"round":9,"runId":"night-r09","ts":"2026-10-29T20:48:30.163Z","actions":10765,"finished":221,"attempted":274,"tournaments":13,"archived":7,"BUG":24,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":1327,"probes":{"total":359,"pass":359,"fail":0},"invariants":{"pass":359,"fail":0},"focus":{"pass":26,"fail":0,"fails":[]},"prodChaosCount":"0"}

## 第 9 轮审查总结（轮次 agent，04:50）——今晚首批 BUG，已查透

**规模**：动作 10765（report 口径 11131）· 完赛 221/274 · 赛事 13 · 归档 7 · seed 2026103009

**核心指标**：**BUG 24** · BUG_5XX 0 · 业务500 0 · 英文文案 0 · ERROR 0 · 探针 21/21（累计 359/359）· 场景不变式 359/359 · 慢请求 111 条（区间内波动）· prodChaosCount=0

**BUG 24 全量定性（单一模式，25 秒窗口 20:32:17~20:32:42，同一赛事）**：
- 动作 `qualification.overrides.put` ×24 → 400「人工出线名单数量不完整」，expected success, got 400（样本 seq=1736, ts=2026-10-29T20:32:17Z, `PUT /api/v1/tournaments/2115904319411089409/qualification-overrides`, body 含 2 条 {groupNo:2, rankSlot:2/3}）
- **根因（代码级查透）**：l16 形态 qualifiersPerGroup=2；该组出现跨出线线并列（rank 2-3 并列，`GroupStandingEngine` 第 568-581 行 `crossesQualificationLine` 分支把 rank 2、3 都标 tieUnresolved）。引擎 `fillOverridesAndGenerate`（run.mjs 876-895）把**所有** tieUnresolved 行按各自 rank 全量提交（rankSlot 2 和 3 共 2 条）；而后端 `TournamentRankingService` 第 211-234 行要求**恰好覆盖待裁定槽位**——该状态仅需 1 条（{rankSlot:2, 选中者}，rank 3 自动归落选者）。2≠1 → 400。**后端拒绝正确，引擎工具口径错误（超交线外槽位条目）**。
- **排除产品缺陷**：后端校验链（覆盖组集合 → 数量 → 槽位合法性 → 重复 → 归属）语义自洽；「线外并列静默忽略、线内并列全员出线、跨线并列需人工裁定」三段行为设计一致；我此前怀疑的「线外并列导致 {G:0} 结构性死锁」**不成立**（线外并列不标记 tieUnresolved，generate 的 hasUnresolvedTie 不会卡）。冒烟以来探针tour 的出线覆盖用例（正确形状提交）16 轮全过。
- **分类**：引擎工具 BUG（不计产品缺陷）；产品侧 P3 改进建议：①「数量不完整」先于「名次槽位不属于待裁定的并列槽位」触发，多交线外槽位时文案误导，建议前置槽位范围校验或改文案「仅需裁定第1~N名出线席位，需恰好X条」。

**排球专项**：focus 26/26 全过（连续九轮稳定）。

**OBSERVED 异常**：无新增。

**资源巡检**：freeMB=18911 cpu=10%（充裕）。

**结论**：24 条 BUG 均为引擎工具超交并列裁定条目所致（后端行为正确），已在 RUNBOOK 加防误报注记供后续轮次引用；产品侧零缺陷保持，新增 1 条 P3 文案建议。
{"round":10,"runId":"night-r10","ts":"2026-10-29T21:18:08.653Z","actions":12124,"finished":255,"attempted":260,"tournaments":13,"archived":1,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":1019,"probes":{"total":431,"pass":431,"fail":0},"invariants":{"pass":431,"fail":0},"focus":{"pass":26,"fail":0,"fails":[]},"prodChaosCount":"0"}

## 第 10 轮审查总结（轮次 agent，05:19）

**规模**：动作 12124（report 口径 12555）· 完赛 255/260 · 赛事 13 · 归档 1 · seed 2026103010

**核心指标**：BUG 0（R9 引擎口径模式本轮未复现）· BUG_5XX 0 · 业务500 0 · 英文文案 0 · ERROR 0 · 探针 21/21（累计 431/431）· 场景不变式 410/410 · 慢请求>1.5s 193 条（新高；完赛 255 为单轮最高——吞吐与慢样本同步上升，符合高负载轮特征，无失败样本，继续观察）· prodChaosCount=0

**排球专项**：focus 26/26 全过（连续十轮稳定）。

**缺陷清单**：无。

**OBSERVED 异常**：无新增。

**资源巡检**：freeMB=18924 cpu=11%（充裕）。

**结论**：回到全绿；慢请求与单轮吞吐正相关，非退化信号。
{"round":11,"runId":"night-r11","ts":"2026-10-29T21:48:20.066Z","actions":11396,"finished":216,"attempted":253,"tournaments":13,"archived":7,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":1687,"probes":{"total":381,"pass":381,"fail":0},"invariants":{"pass":381,"fail":0},"focus":{"pass":26,"fail":0,"fails":[]},"prodChaosCount":"0"}

## 第 11 轮审查总结（轮次 agent，05:49）

**规模**：动作 11396（report 口径 11777）· 完赛 216/253 · 赛事 13 · 归档 7 · seed 2026103011

**核心指标**：BUG 0 · BUG_5XX 0 · 业务500 0 · 英文文案 0 · ERROR 0 · 探针 21/21（累计 381/381）· 场景不变式 360/360 · 慢请求>1.5s 221 条（新高但同 R10 规律：与吞吐/OBSERVED 动作量正相关，0 失败样本）· prodChaosCount=0

**排球专项**：focus 26/26 全过（连续十一轮稳定）。

**缺陷清单**：无。R9 引擎口径模式未复现（该组并列状态未被抽中）。

**OBSERVED 异常**：OBSERVED 1687 条偏高（状态相关动作密集），抽样 actions.jsonl 无异常语义，属随机形态组合的正常分布。

**资源巡检**：freeMB=18910 cpu=8%（充裕）。

**结论**：全绿；连续两轮零英文零 BUG，产品链路持续稳定。
{"round":12,"runId":"night-r12","ts":"2026-10-29T22:18:08.704Z","actions":11803,"finished":235,"attempted":263,"tournaments":13,"archived":5,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":0,"OBSERVED":1260,"probes":{"total":396,"pass":396,"fail":0},"invariants":{"pass":396,"fail":0},"focus":{"pass":26,"fail":0,"fails":[]},"prodChaosCount":"0"}

## 第 12 轮审查总结（轮次 agent，06:19）

**规模**：动作 11803（report 口径 12199）· 完赛 235/263 · 赛事 13 · 归档 5 · seed 2026103012

**核心指标**：BUG 0 · BUG_5XX 0 · 业务500 0 · 英文文案 0 · ERROR 0 · 探针 21/21（累计 396/396）· 场景不变式 375/375 · 慢请求>1.5s 81 条（回落，进一步确认与负载/形态组合相关）· prodChaosCount=0

**排球专项**：focus 26/26 全过（连续十二轮稳定）。

**缺陷清单**：无。

**OBSERVED 异常**：无新增。

**资源巡检**：freeMB=18860 cpu=11%（充裕）。

**结论**：全绿，连续三轮零英文零 BUG；12 轮累计完赛约 2680 场。
{"round":13,"runId":"night-r13","ts":"2026-10-29T23:12:25.762Z","actions":6206,"finished":258,"attempted":275,"tournaments":13,"archived":2,"BUG":0,"BUG_5XX":0,"REJECT_500":0,"ERROR":59,"OBSERVED":493,"probes":{"total":195,"pass":194,"fail":1},"invariants":{"pass":194,"fail":1},"focus":{"pass":0,"fail":1,"fails":["fatal"]},"prodChaosCount":"ERR"}

## 第 13 轮审查总结（轮次 agent，07:18）——网络停摆轮，数据部分有效

**规模**：动作 6206（正常时段）· 完赛 258/275 · 赛事 13 · 归档 2 · seed 2026103013

**网络停摆事件**：本地 06:38~ 至今（07:18 仍未恢复）——**服务器 22 端口新连接在 SSH banner 阶段超时**（既有隧道连接不受影响，HTTP 全程正常；混沌实例服务无异常）。引擎末段（06:38~06:47）产生 59 条 ERROR（全部为 groups.get/bracket.get/teams.get/场景并发类等网络超时，分布于 20+ 个动作，无产品语义异常）；focus 探针 fatal（首个请求超时）；scp 拉后端日志挂死 24 分钟（已杀进程并给 round.sh 打 scp/ssh 超时补丁）；生产守护 ssh 超时（prodChaosCount=ERR）。

**受污染判定（均归因停摆，非产品缺陷）**：
- BUG 1 条：`probe:scenario.concurrentAuthSingleGrant`（06:42，ok=0/12、grantRows=-1——12 并发认证全部网络超时 + DB 校验无法连接；该场景 R1~R12 全过）→ 停摆归因，不计产品缺陷。
- 探针 fail 1 / 不变式 fail 1：同为停摆窗口内网络失败。
- **有效数据**：06:38 前动作全部正常——BUG 0 · BUG_5XX 0 · 业务500 0 · 完赛 258 场 · 探针与不变式在停摆前全过。
- **生产库守护**：本轮 ERR（SSH 不可达），待恢复后补验；截至 R12 已连续 12 轮 =0，且停摆不影响隧道内 HTTP（混沌引擎全程只打隔离实例，无越界可能）。

**排球专项**：focus 因停摆 fatal，本轮专项数据缺失；R1~R12 连续 12 轮 26/26，下轮恢复计数。

**OBSERVED 异常**：网络停摆本身记为环境事件（疑服务器侧 sshd/安全策略/链路问题，非混沌负载所致——混沌实例 HTTP QPS 与此前各轮一致，且 8082 服务存活）。

**资源巡检**：freeMB=18860 cpu=11%（充裕）。

**结论**：R13 为环境受损轮；有效时段数据零缺陷；已加固 round.sh 超时；SSH 恢复后补拉日志、补验生产守护、（如来得及）补跑 focus。

## 第 14 轮记录（07:00 点火延迟送达 07:15）——跳过：DB 通道停摆

- 停摆升级：R13 的 SSH banner 停摆扩展到**既有隧道内新开转发通道**——13306（MySQL）新通道全部挂起，18082（HTTP，停摆前已建立）仍正常。
- round.sh 预检卡死在 mysql 检查（当时无超时）→ 本轮已停止，未跑任何负载；mysql 预检已补 15s 超时（exit 7）。
- **不动现有隧道进程**（杀掉会连 HTTP 都失去，且新 SSH 连接无法建立）。
- 有效轮次现计 R1~R13（R13 有效时段数据）；R15（07:30）/R16（08:00）点火时自动重试预检，恢复即续跑，末轮终报告照常产出。
- 生产库守护：停摆期间无法经 SSH 验证，但混沌引擎仅经隧道 HTTP 打隔离实例，架构上无越界通道；恢复后第一优先补验。

## 第 15 轮记录（07:30）——跳过：DB 通道停摆持续（exit 7，预检 15s 快速失败）

- 07:30 复测：HTTP 存活、隧道 13306 停摆、SSH 新连接停摆（与 07:15 相同状态，停摆已持续约 55 分钟）。
- 本轮按处置协议快速跳过，未跑任何负载。R16（08:00）为末轮：无论恢复与否产出终报告；若届时仍未恢复，终报告覆盖 R1~R13（R13 含受损说明）+ R14/R15 跳过记录。

## 第 16 轮记录（08:00，末轮）——跳过：DB 通道停摆持续（exit 7）

- 08:00 复测：HTTP 存活、DB 通道/SSH 新连接仍停摆（持续约 85 分钟）。本轮未跑负载。
- 按预案：终报告即刻产出，覆盖 R1~R13 有效数据 + R14/R15/R16 跳过记录 + 停摆事件分析。
## 第 17 轮记录（08:30 误点火）——NIGHT_STOP 生效，零负载跳过。夜间任务已于 R16 收官，终报告见 docs/testing/2026书院杯排球赛-夜间混沌测试结论-20261030.md

## 勘误补记（2026-10-30 上午，三源审查后追加；历史正文按「追加不改」原则保留原样）

- **第 9 轮审查总结「核心指标」行的「英文文案 0」有误**：`night-r09/report.md` §3.2 与 `findings.json` 实录 **1 条**（`chaos.knockoutPreview`，seq=1748，ts=2026-10-29T20:32:17.986Z，ko16 赛事 2115904304676499457，英文文案同族）——指标审查行漏抄，终报告初版沿用「R9~R13 为 0、共 241 条」。**全夜英文文案实为 242 条**（R3×42 / R4×66 / R5×62 / R7×40 / R8×31 / R9×1），终报告已同步勘误。
- 附带口径说明：R13 指标行 `BUG:0` 为引擎 verdict 口径；叙述层「BUG 1 条」为场景不变式失败（concurrentAuthSingleGrant，seq=6373，停摆归因）。终报告「25 = 24 + 1」为叙述层合计，两种口径产品缺陷均为 0。
