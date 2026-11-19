# AI 建赛 · LLM 选型 Spike（GLM-5.3-Flash vs DeepSeek-flash）

> 目的：为「创建比赛 agent」的秩序册结构化抽取选定 LLM API。全部结论基于 2026-11-16 抓取的官方文档/条款原文，引文见逐项依据。查不到的信息明确标注「未查到」，未经第三方脑补。

## 一、结论矩阵（3 项决策事实 × 2 家候选）

| 决策事实 | 智谱 GLM-5.3-Flash（`glm-5.3-flash`） | DeepSeek-flash（V4.1-Flash-1017，模型名 `deepseek-flash`） |
|---|---|---|
| ① 结构化输出 / vision / 端点 / Java 直调 | JSON 模式 `response_format={"type":"json_object"}` ✓；Function Calling ✓；**无 json_schema 严格约束解码（未查到）**，schema 靠 system prompt + 客户端校验。**原生多模态**：`image_url`（URL/Base64）直接喂图，图片折算 token 计价（¥0.8/M 输入，同文本价；官方未公布每图折算公式）。OpenAI 兼容端点 `https://open.bigmodel.cn/api/paas/v4/`；官方提供 curl/OkHttp+Jackson 的纯 HTTP Java 示例 → 直调可行 | JSON Output `response_format={"type":"json_object"}` ✓；Tool Calls ✓；同样**无严格 schema 约束解码（未查到）**。Vision：`deepseek-flash` 支持「图像理解」✓（v4-pro 不支持），图片计价规则未查到单独条款（按 token 口径）。OpenAI 格式端点 `https://api.deepseek.com`（另有 Anthropic 格式 `/anthropic`）；REST+Bearer，纯 HTTP 直调可行 |
| ② API 数据是否默认用于训练 / 零留存 | **未见「默认拿 API 输入训练」的明文授权**：服务协议只承诺「除提供服务所必需外不做未获授权的使用」「最小必要范围内存储并匿名化加密」；隐私政策仅声明**匿名化后**的数据可用于训练且无需再征同意。零留存：2026-09 上线「数据内容不留存」功能，MaaS 控制台申请开通，生效后输入输出不落盘、不用于训练（例外：Batch/File API、合规核查留存 30 天+） | **协议明文：默认可用于训练**。用户协议 4.3：经加密+严格去标识化后「可能将输入及对应输出用于模型训练和服务优化」；退出方式为产品内关闭「数据用于优化体验」开关（API 场景如何退出未单独说明，未查到 API 零留存条款；企业协议未公开） |
| ③ 价格（元/百万 tokens，输入/输出/缓存命中）与单场成本 | ¥0.8 / ¥2.8 / ¥0.23（缓存存储限时免费）。**40k 入 + 8k 出 ≈ ¥0.055/场** | 高峰 ¥2 / ¥8 / ¥0.04；**空闲时段减半**：¥1 / ¥4 / ¥0.02。高峰 40k+8k ≈ **¥0.144/场**，空闲 ≈ **¥0.072/场**（高峰=工作日 9–12、14–18 点，其余含周末全为空闲）。**双模型合计 ≈ ¥0.13–0.20/场**，千场也仅 ¥130–200，成本不构成选型约束 |

注：GLM-5.3-Flash 仅支持 thinking=enabled（思考不可关，输出含思考 token）；DeepSeek-flash 默认 thinking 但可切非思考模式——抽取类任务两家的「输出 token」都可能高于预算口径。

## 二、逐项依据（URL + 关键引文 + 日期）

### 智谱（bigmodel.cn）

1. **价格**：https://docs.bigmodel.cn/cn/guide/start/pricing（访问 2026-11-16）
   > 「GLM-5.3-Flash | 上下文 1M | 输入 0.8 | 输出 2.8 | 缓存存储 限时免费 | 缓存命中 0.23 | 输入模态：图片、视频、文件、文本」（元/百万 Tokens）
   > 「缓存存储当前限时免费」「Batch API…5 折」
2. **结构化输出**：https://docs.bigmodel.cn/cn/guide/capabilities/struct-output（访问 2026-11-16）
   > 「结构化输出（JSON 模式）…`response_format`：设置为 `{"type": "json_object"}` 启用 JSON 模式」；官方示例均为「schema 写进 system prompt + 本地 jsonschema 校验」，未见服务端 schema 约束。
3. **Function Calling / vision**：https://docs.bigmodel.cn/cn/guide/models/vlm/glm-5.3-flash（访问 2026-11-16）
   > 「能力支持：思考模式…Function Calling：强大的工具调用能力…结构化输出：支持 JSON 等结构化格式输出…视觉理解：原生多模态输入，支持图片，视频，文件」
   > 「图片参数：在 `messages[].content[]` 中添加 `type: image_url` 内容块，通过 `image_url.url` 传入图片 URL（推荐）或 Base64 Data URL」；`thinking.type` 仅支持 `enabled`。
4. **OpenAI 兼容端点**：https://docs.bigmodel.cn/cn/guide/develop/openai/introduction.md（访问 2026-11-16）
   > 「智谱提供与 OpenAI API 兼容的接口…只需要简单修改 API 密钥和基础 URL」；`base_url="https://open.bigmodel.cn/api/paas/v4/"`。
5. **HTTP 直调（含 Java 示例）**：https://docs.bigmodel.cn/cn/guide/develop/http/introduction.md（访问 2026-11-16）
   > 「请求端点(通用API)：https://open.bigmodel.cn/api/paas/v4/」「Authorization: Bearer YOUR_API_KEY」；页面含官方 OkHttp+Jackson 的 Java 调用示例 → **Java 不加 SDK、直接 HTTP+JSON 可行性官方确认**。
6. **服务协议**：https://docs.bigmodel.cn/cn/terms/service-agreement（访问 2026-11-16）
   > 4.4「…处理的数据，均为您的数据，您完全拥有您的数据」；4.5「除为您提供服务所必需外，智谱不会进行任何未获授权的使用及披露」；4.6「智谱仅在为您提供服务和满足合规要求所需的最小必要范围内存储您的数据，且会进行必要的匿名化和加密处理」。（协议未含发布日期）
7. **隐私政策**（生效 2025-05-20）：https://docs.bigmodel.cn/cn/terms/privacy-policy（访问 2026-11-16）
   > 「若我们…使得数据接收方无法重新识别特定个人且不能复原，或我们可能会对收集的信息进行匿名化的研究…（**包括使用匿名数据进行机器学习或模型算法训练**），…此类处理后数据的使用无需另行征得您的同意」——即明文训练授权仅覆盖**匿名化后**的数据。
8. **零留存「数据内容不留存」**：官方独立文档页未查到；媒体（引官方公告）：联合早报 2026-09-21 https://www.zaobao.com.sg/news/china/story20260921-9707915 、IT之家 https://www.ithome.com/1/005/012.htm
   > 「企业及开发者可通过 MaaS 控制台提交开通申请；生效后平台不对模型调用的输入、输出做静态存储…不用于模型迭代训练」「Batch API、File API 等需持久化的功能不在覆盖范围内；违规核查情形可能留存 30 天及以上」
   > 第三方佐证（证据中等）：团队套餐协议含「数据默认不用于模型训练」（https://docs.bigmodel.cn/cn/terms/subscription-agreement-team ）。

### DeepSeek（platform.deepseek.com / api-docs.deepseek.com）

9. **价格（中文/人民币）**：https://api-docs.deepseek.com/zh-cn/quick_start/pricing（访问 2026-11-16）
   > 「模型 deepseek-flash（DeepSeek-V4.1-Flash-1017）…缓存命中：空闲 0.02元/高峰 0.04元；缓存未命中：空闲 1元/高峰 2元；输出：空闲 4元/高峰 8元」；「旧模型名 deepseek-v4-flash 仍可调用…按 Flash 价格计费」；「高峰时段=北京时间周一至五（不含法定节假日）9:00-12:00、14:00-18:00」；并发限制 2500。美元价（英文页 https://api-docs.deepseek.com/quick_start/pricing ）：缓存命中 $0.003–0.006、缓存未命中 $0.15–0.30、输出 $0.60–1.20。
10. **JSON Output / Tool Calls / Vision**：https://api-docs.deepseek.com/quick_start/pricing 功能表 + https://api-docs.deepseek.com/guides/json_mode（均访问 2026-11-16）
    > 功能表：「Json Output ✓、Tool Calls ✓、Vision ✓（仅 deepseek-flash）」；json_mode 示例：「`model="deepseek-flash"`, `response_format={'type': 'json_object'}`，`base_url="https://api.deepseek.com"`」。
11. **端点**：同上定价页：「BASE URL (OpenAI 格式)：https://api.deepseek.com；BASE URL (Anthropic 格式)：https://api.deepseek.com/anthropic」→ 标准 REST + Bearer，纯 HTTP 直调可行（官方 json_mode 示例即 openai 库改 base_url 的等价 HTTP 调用）。
12. **用户协议**（更新 2025-09-05）：https://platform.deepseek.com/downloads/DeepSeek%20Terms%20of%20Use.html（访问 2026-11-16）
    > 1.1 服务形态明确包含「应用程序编程接口（API）」；**4.3：「在经安全加密技术处理、严格去标识化且无法重新识别特定个人的前提下，我们可能会将服务所收集的输入及对应输出，用于模型训练和服务的优化」…「如您拒绝将您的数据用于模型训练，可以在产品内通过关闭“数据用于优化体验”来选择退出」**。
13. **隐私政策**（更新 2026-02-10）：https://platform.deepseek.com/downloads/DeepSeek%20Privacy%20Policy.html（访问 2026-11-16）
    > 智能对话节同口径「可能会将…输入及对应输出，用于 DeepSeek 模型训练」+ 产品内关闭「数据用于优化体验」退出；开放平台节仅列实名/邮箱/支付信息收集，**未见 API 数据零留存或 API 专属退出条款**（API 专属 FAQ 页抓取失败，未查到补充条款）。数据存储于中国境内。

### 未查到项汇总
- 两家的「json_schema 严格结构化输出（约束解码）」均未查到（JSON 模式 ≠ schema 约束）。
- GLM 图片→token 折算公式、DeepSeek 图片计价细则：未查到。
- DeepSeek API 专属零留存/企业数据处理协议公开条款：未查到。智谱「数据不留存」官方独立文档页：未查到（以控制台申请入口为准）。

## 三、对我们选型的影响（≤5 条）

1. **成本可忽略**：单场 ¥0.055（GLM）~ ¥0.144（DS 高峰），双跑 A/B 也 <¥0.2/场 → 选型应按「抽取质量 + 数据合规」定，不为钱折价。
2. **合规上 GLM 默认姿态更稳**：GLM 条款只授权匿名化数据训练且有可申请的零留存；DeepSeek 条款明文默认可用于训练（去标识化前提），比赛秩序册含大量学生姓名/个人信息时优先 GLM，或对 DS 走企业协议+书面数据处理约定后再用。
3. **两家的 JSON 模式都非严格约束解码**：Java 侧必须自建「解析失败→校验失败→重试（退避）→人工兜底」管线，schema 靠 prompt 描述 + Jackson/本地校验；这一层两边实现完全同构，利于双模型热切换。
4. **GLM-5.3-Flash 的多模态是差异化优势**：秩序册若是扫描件/截图可直接 `image_url` 喂图省 OCR 环节；DeepSeek-flash 虽也支持图像理解，但计价与精度细节未查到，POC 需实测。GLM 注意其 thinking 不可关，输出预算要放大；DeepSeek 记得切非思考模式。
5. **DeepSeek 高峰/空闲差价 2 倍**：若最终双模型并用，建赛是异步任务，可把 DeepSeek 调用调度到空闲时段（晚 6 点后/周末）自动省一半。

## 四、需要人工完成的事

1. **注册+实名**：智谱 bigmodel.cn 注册并实名（个人：姓名+身份证+手持照；企业：法人姓名/身份证/营业执照/对公账户）；DeepSeek platform.deepseek.com 注册并实名（个人或企业认证）。
2. **充值**：两家均预充值计费；智谱新客有 30 天体验金可先白嫖 POC。建议各充 ¥50 起步即可跑数月量级的 POC。
3. **签发 API Key 并入配置中心**：智谱 `https://bigmodel.cn/usercenter/proj-mgmt/apikeys`（Bearer 直用即可，无需 JWT）；DeepSeek 平台内生成 Key。
4. **数据合规动作（若秩序册含个人信息）**：① 智谱：在 MaaS 控制台申请开通「数据内容不留存」；② DeepSeek：API 场景的退出方式需发邮件至 api-service@deepseek.com 确认/走企业协议，或干脆 GLM 为主、DS 仅做非个人信息字段对照实验。
5. **重跑本 spike 的核对项**：两家价格变动频繁（页面自述保留调价权），上线前复核定价页；智谱「不留存」生效范围以控制台确认为准。

## 五、Qwen 备选方案调研记录（2026-11-17）

> 背景：2026-11-17 曾评估把主力解析模型从智谱 GLM-5.3-Flash 切到阿里云百炼 Qwen（`qwen3.8-flash`，token plan），
> 以规避智谱「五小时限额频繁被用满」的问题（单次导入 7~13 次 LLM 往返，撞限流窗口即整批失败）。
> **结论：不切换，主力保持 GLM-5.3-Flash；Qwen 作为已调研完毕的备选方案记录在案。** 代码与配置未做任何改动。

### 1. 决策记录（用户裁决）
- **保持智谱 GLM-5.3-Flash 为主力**：多接一家厂商意味着双套 Key/配额/计费/条款管理成本，当前量级不值得；
  智谱限额问题的应对方式是**克制使用**（控制单任务 LLM 调用数、`MAX_LLM_CALLS=100` 熔断已有，避免连续批量导入撞窗口）。
  （2026-11-18 联调实测更新：熔断上限 40 → 100。旧值 40 是单文件时代假设；多文件/多 sheet 名册分片再乘交叉模型后，14 队合法导入即需 40+ 次，会被误判 FAILED(QUOTA)。熔断防 runaway 的语义保留，超限仍整单中止。）
- **Qwen token plan 记为备选**：若后续出现「限额频繁阻断真实用户建赛」的实测证据，按本节 §4 清单一次性启用，调研结论无需重做。
- 交叉校验侧 DeepSeek-flash 角色不变（本次讨论未涉及 DS 改动）。

### 2. 已核实结论（百炼 Qwen 三项决策事实，来源为官方文档原文）

2.1 **JSON 模式 ✅**：`qwen3.8-flash` 支持 `response_format={"type":"json_object"}`
（https://help.aliyun.com/zh/model-studio/qwen-structured-output）。
- **集成坑（启用时必须注意）**：百炼要求请求 `messages` 中必须出现字面量 "JSON"，否则服务端直接报错。
  本项目 `PromptBuilder.systemPrompt()` 硬性规则 2「输出必须是一个严格合法的 JSON 对象」已天然满足
  （每次调用都带系统提示），勘探/规则映射/名册三处任务提示另各有「输出 JSON 结构：」行；
  已在 `PromptBuilder` 类 javadoc 与 `systemPrompt()` 方法注释加防误删提醒（对 GLM 无害、双厂商通用）。
- JSON Schema 严格约束解码在多模态场景可能受限 ⇒ 现有「prompt 描述 schema + Jackson 本地校验 + 1 次带错误说明重试」管线保持不变（同 §三.3 结论）。

2.2 **视觉 ✅（优于预期）**：`qwen3.8-flash` 原生多模态，支持文本/图像/视频输入
（https://help.aliyun.com/zh/model-studio/qwen3-8-flash）。⇒ 若启用，P2 扫描页视觉通道可直接用同一主力模型，
**无需另配 qwen-vl 或补 OCR 环节**：原 GLM-5.3-Flash 的「多模态差异化优势」（§三.4）在 Qwen 侧同样成立，不构成切换障碍。

2.3 **数据条款 ✅（合规姿态可接受，但口径与智谱不同）**：百炼官方承诺「绝不会将您的数据用于模型训练」
（https://help.aliyun.com/zh/model-studio/privacy-notice、
https://help.aliyun.com/zh/model-studio/faq-about-alibaba-cloud-model-studio）。
- **注意差异**：「不用于训练」≠「零留存」——百炼**无零留存选项**，调用数据仍依法存储。
  对照 §一 ②：GLM 可在 MaaS 控制台申请「数据内容不留存」、DeepSeek 明文默认可用于训练；
  Qwen 侧为「明确不训练 + 会留存」。秩序册含学生姓名等个人信息，若启用需在校方/主办方协议中按「委托处理 + 云端留存」披露。

### 3. 未核实项（启用前需补测，本次未下结论）
3.1 **thinking 与输出预算**：`qwen3.8-flash` 推理是否可关、输出 token 口径；`llm.max-tokens` 是按「GLM thinking 不可关」定的（§一 注），Qwen 侧需复核偏大还是偏小。
   （2026-11-18 联调实测更新：8192 → 16384。`max_tokens` 是**输出总量上限（含 thinking 推理 token）**而非目标用量；旧值 8192 被推理吃满——job8 规则映射两次 attempt 均 `completion_tokens=8192` 而正文 0 字符，JSON 截断→非法 JSON→转人工。放开到 16384 只是抬高上限，模型 JSON 写完即停，实际用量不随上限上涨。）
   （2026-11-19 二次发作更新：16384 → **32768**，且上面「用量不随上限上涨」的假设对思考模型**不成立**——正文长度由 thinking 决定，上限只决定 thinking 天花板。实测复杂多形态/大文档 8/8 次返回 HTTP 200 + `content=""` + `completion_tokens` **精确=16384**（同批 640 次非空调用最大只到 15016），即复杂文档的推理本身就能吃满 16384；简单样本 thinking 仅 100–1500 token 故一直满分。日志证据与判定见 `backend/target/diag-glm-empty-content.md`。）
   （2026-11-19 **官方参数页查证**（https://docs.bigmodel.cn/cn/guide/start/concept-param）：`glm-5.3-flash` 默认 `max_tokens` **65536**、最大 **131072** ⇒ 32768 仍属保守，必要时可继续抬；`thinking.type` 对 GLM-5.3/5.3-Flash/5.3-FlashX **强制 enabled（不可关）**；但 GLM-5.2+ 另有 **`reasoning_effort`**（GLM-5.3-Flash 仅 `max|high|low`，**默认 `max`=深度思考**，`low`=轻量思考）——这才是 thinking token 的对症旋钮。代码侧已接线 `llm.reasoning-effort`（留空=不下发，行为不变），是否切 `low` 需黄金样本 A/B 抽查后决定（参 §3.3）。）
3.2 **限流形态**：token plan 是否仍带等价窗口限流——切换动机本就是解限流，启用前须实测确认「五小时限额」类问题消失。
3.3 **黄金样本回归**：提示词无需改（`PROMPT_VERSION=v1` 不动），但主力模型换了，按实施方案 §8，`samples/` 黄金样本 A/B 重跑是启用验收动作。
3.4 **百炼图片→token 折算公式**：与 §「未查到项汇总」中 GLM 同类问题，P2 落地前实测。

### 4. 切换支持（2026-11-18 已落地：角色槽位 + 厂家预设池，原「未来启用切换清单」作废）

> **现已支持多厂家零代码切换**：改 `LLM_PRIMARY` / `LLM_CROSSCHECK` 环境变量（或 application.yml 的
> `llm.primary` / `llm.crosscheck` 一行）即可切换主力/交叉模型，无需改任何代码。
> 预设池（`llm.providers.*`）预置三个 profile：**glm（智谱）/ qwen（阿里云百炼）/ deepseek**，
> 新增厂家 = providers 下加一个 profile 配置即可。

| 操作 | 做法 |
|---|---|
| 主力切 Qwen | 设 `LLM_PRIMARY=qwen` + 配 `QWEN_API_KEY`（百炼签发），保留 `GLM_*` 可随时回退 |
| 关闭交叉 | 设 `LLM_CROSSCHECK=none`（disagreements 为空，置信合成仍走规则校验+锚定） |
| 交叉换家 | 设 `LLM_CROSSCHECK=glm`（任意已配置 profile 名） |
| 新增厂家 | yml `llm.providers.<名>={api-key,base-url,model}`（环境变量占位）即可被槽位引用 |

- 兼容约定（沿用本节原清单裁决）：DB 列 `model_gl/model_ds` **不改名**（写入实际 model 标识串，
  实体 Javadoc 已注明历史列名语义）；草稿 schema `crossCheck.disagreements[].glm/ds` **键名不改**
  （语义=主力值/交叉值，admin-web 复核页按钮文案已改通用「主力/交叉」）；
  未配置主力 api-key 时导入功能整体降级关闭（`LLM_NOT_CONFIGURED`）行为不变。
- 环境变量沿用原名：`GLM_API_KEY/GLM_MODEL/GLM_BASE_URL`、`QWEN_API_KEY/QWEN_MODEL/QWEN_BASE_URL`、
  `DS_API_KEY/DS_MODEL/DS_BASE_URL`（deepseek profile 沿用 DS_ 前缀，部署侧零改动）。
- 本节 §2 的百炼 JSON 关键词坑仍适用：PromptBuilder 系统提示含字面量 "JSON"，切 Qwen 无需改提示词；
  §3 未核实项（thinking/限流/黄金样本回归）仍是启用 Qwen 主力前的验收动作。

---
*抓取与核验：2026-11-16，由 AI agent 经官方文档直抓 + 条款原文抓取完成；未查到项均已如实标注。*
