# ETS100 答案读取 · Shizuku 本地 + 云端双模式

一个 Android 小工具，用来读取「e听说 (ETS100)」听说作业的题目与参考答案，并对云端作业做提交。
两种读取方式共用同一套纯 Java 解析器：

| 模式 | 数据来源 | 需要什么 | 是否联网 |
| --- | --- | --- | --- |
| **本地读取** | 手机里 e听说 已下载的 `Android/data/com.ets100.secondary/.../resource/*/content.json` | Shizuku 授权（或系统允许直读） | 不用网 |
| **云端读取** | 你自己的 e听说 账号 + 官方接口 + CDN 资源包 | 账号登录 | 只连 `api.ets100.com` / `cdn.subject.ets100.com` |

在此基础上还有：**自动完成**（按官方流程逐题提交云端作业，分数和用时可以自己填）、**逐题录音**
（录的音频会作为该题作答上传）、**历史作业**（待完成 / 已完成 / 已过期都能翻）和**被顶号自动重登**。

直接安装：`dist/ETS100-answer-offline-1.4.0.apk`（minSdk 26，约 190 KB）。

> 仅供个人学习交流。请只用自己账号下的作业，不要用于考试；云端登录可能把官方客户端挤下线（顶号）。
> 本项目不是 [laststudio/Fuck_ets100](https://github.com/laststudio/Fuck_ets100) 的代码，而是按它文档里的协议
> 重新写的一个轻量实现：没有账号服务、没有激活码、没有原生鉴权库。

## 功能一览

- **本地读取**：Shizuku 执行 `sh` 扫描资源包，按下载时间分组，纯 Java 解析题干/答案/选项/听力原文；
  按资源包数量与题型自动判断广东/北京、初中/高中，支持 `res.json` 模板的题型名与官方题号。
- **云端读取**：登录后合并「待完成 / 已完成 / 已过期」三类作业，可筛选；点开就下载加密 ZIP、
  用 ZIP 尾部派生的 64 位密码解压，再解析 `content.json`。
- **自动完成**：分数（默认满分，可填任意分）和总用时（分钟，留空按题量自动）都可调，并会记住上次的值；
  逐题打印服务端回执，结果框显示官方回读分和官方明细条数。
- **逐题录音**：答案页里每道题（含朗读大题）都有「录音 / 试听 / 删除」，直接在当前页录 16 kHz WAV，
  不再弹二级菜单；提交时这道题上传你的录音，没录的题上传静音占位。
- **逐题分数**：每题可以单独填「本题分数（0–5）」，提交时按它上报这一题的 ISE 分；
  留空则沿用整体分数统一分配（平均分决定上报得分率）。
- **合成语音 / 声音克隆**：顶部「合成语音」里填 tts.ai API Key、选参考录音，点「开始克隆（整卷）」
  一键给整卷生成作答音频；也可以「免费 TTS（整卷）」或「全部清除」（二次确认）。
- **稳一点的小细节**：token 失效（被顶号）时用 Keystore 加密保存的密码自动重登；
  请求日志可一键复制，方便排查“提交成功但没分”这类问题。

## 本地模式

1. 借 Shizuku 的权限执行 `sh`，列出并读取
   `/storage/emulated/0/Android/data/com.ets100.secondary/files/Download/ETS_secondary/resource/`；
   （若系统本身允许直接读该目录，则自动降级为直读，不需要 Shizuku。）
2. 按资源包目录的修改时间分组（相邻 ≤2.5s 视为同一套试卷），最新下载的排在最前。
3. 解析每个资源包的 `content.json`，按 `structure_type` 提取题目、答案、选项、听力原文：
   - `collector.role` / `collector.3q5a` / `collector.dialogue` → `info.question[].std[].value`
   - `collector.choose` → `info.xtlist[].answer` + `xxlist[]`
   - `collector.fill` → `info.std[].xth` + `value`
   - `collector.picture` → `info.std[].value` + `info.value`
   - `collector.read` → `info.value`（原文，无答案）
4. 用地区规则（3/7/10/13 个资源包 + 题型组合）判断广东/北京、初中/高中，套用对应题型标题与顺序；
   能找到 `res.json` 模板时优先用模板的题型名、大题顺序和官方题号。
5. 文本清洗：去 `ets_thN` 前缀、`<br>`/`<p>` 转行、去 HTML 标签、去零宽空格。

## 云端模式

接口协议来自仓库文档 `ets读取/API_DOC.md` 与 `云端模式逻辑文档.md`：

```
POST /user/login           手机号 + 密码 + 设备码 → token（code=30014 时自动调 /user/rebind-code 绑定）
POST /m/ecard/list         → parent_account_id
POST /g/homework/list      → base_url + data[].struct.contents[]（group_name / url）
GET  cdn.subject.ets100.com/<url>   → 加密 ZIP
```

- 请求签名：`MD5(pid + timestamp + base64(body) + secret)`，头里带 `version/sign/pid/time`。
- ZIP 解压密码由文件尾部 336 字节推出：校验 `MSTCHINA`/`EPLAT` 标记 → 取偏移 16 的 128 字节种子 →
  `MD5(seed)` 大写 + `MD5(上一次结果的 ASCII)` 大写 = 64 字符密码，用 zip4j 解压（支持 AES 与 ZipCrypto）。
- 解压出的 `content.json` 与本地模式走同一套解析器，题型标题用接口返回的 `group_name`。

几点实现取舍：

| 上游做法 | 本项目 |
| --- | --- |
| 明文保存密码，每次加载列表都重新登录 | 默认不保存密码；可勾选「记住密码」，用 Android Keystore 的 AES-GCM 加密后存本机，被官方顶号时用它自动重登 |
| 下载时信任所有证书 | 只对 `cdn.subject.ets100.com` 放宽**主机名**校验，并要求证书主体确实是网宿那张（`CN=default.chinanetcenter.com`），证书链校验保留 |
| 自动解绑/换绑设备 | 只在登录返回 `code=30014` 时走一次文档中的绑定接口，不做任何额外解绑 |

> ⚠️ 云端模式会用你的账号登录官方接口，同一账号可能把官方客户端顶下线；不要在做题/录音提交时使用。

## 自动完成（云端作业）

云端作业卡片上有「自动完成」按钮，按官方流程把整套作业做完并回传（协议来自
`feature/read/AutoCompleteEngine.kt`、`ets_auto_complete`）：

```
g/homework/checkstart      → 拿最新 resource_id
m/homework/info            → 官方卷面总分 total_point
g/homework/score-drop      → 清掉旧分
g/set/ppr-res              → 题目资源绑定
逐题：
  m/file/pre-upload        → 文件 id（音频 / 评分 XML 各一次）
  system/oss-config        → OSS 直传凭据
  POST 表单到 OSS          → 回填 upload_file_url / detail_file_url
  m/audio/sync-v2          → 逐题记分（score / score_detail / 用时 / seq_id）
m/homework/set-use-time    → 总用时
g/homework/report-score    → 得分率（百万分制）+ 完成率
m/homework/submit          → 提交
m/homework/info            → 回读官方成绩
```

- 作答音频用与上游一致的**静音 mp3 占位**（`FF FB 90 00` + 32 字节），评分用本地生成的
  0–5 分档案 + `xml_result/rec_paper/sentence/word/syll` 评分 XML。
- 云端列表里每份作业的按钮是「查看答案」；打开答案后，**详情页顶部的「自动完成」**才是提交入口。
  详情页里每道题（含朗读大题）都带「录音」按钮，可以对该题单独录一段 WAV（16kHz），
  提交时会把它作为这道题的作答音频直传 OSS；没录的题仍然上传静音占位。分数始终按你填的数字上报。
- 点「自动完成」会先弹设置框：
  **要上报的分数**（留空 = 满分，超过卷面分会自动压到卷面分）与**总用时**（分钟，留空按题量自动），
  两个值会记住上次填的。逐题 ISE = 5.00 × (分数 ÷ 卷面分)，`homework_score_rate` = 分数 ÷ 卷面分；
  用时按题型权重（选择 10 秒、其他 15 秒）分摊到每题并累加成 sync 的 `use_time`。
- 上报后回读官方分数；若官方还是 0，会再补报一次并回读，结果框里也会提示“官方暂未给出分数”。
- 词汇/PK/模拟考试类作业走的是另一套接口（`start-word-pk` / `exam-struct` 等），当前版本只实现了
  普通作业这一条链路，遇到这类作业会在设置框里给出提醒。
- 不做上游那套“扣分分布”拟真逻辑（按题随机扣分、看起来像真人）；需要的话可以再补。
- 只对云端作业可用（需要 `homework_id`）；本地扫描出来的试卷没有作业 id，不能提交。
- 提交前会弹窗二次确认：成绩会真实记入账号，旧分会被覆盖。

## 语音合成与声音克隆

用的都是 [tts.ai](https://tts.ai) 的接口（`/v1/tts/` 与 `/v1/voice-clone/`），只有这一个第三方域名，
不经过任何中间服务器：

| 方式 | 需要什么 | 结果 |
| --- | --- | --- |
| **免费 TTS**（默认） | 什么都不用 | `kokoro` 等免费模型，英文/中文都行，匿名每天 5000 字符额度 |
| **声音克隆** | tts.ai 的 API Key + 一段 10–30 秒你的参考录音 | `cosyvoice3` / `chatterbox` 等克隆模型，用你的音色读这道题的答案文本 |

- 入口：答案页顶部「合成语音」→ 填 API Key、选参考录音 →「开始克隆（整卷）」；
  同一个弹窗里有「免费 TTS（整卷）」和「全部清除」（会二次确认，删掉本题卷所有音频）。
- 合成/录制的音频都按题号存在 `files/rec/<homeworkId>/<题号>.wav`，自动完成时逐题上传，
  分数依旧按你填的数字上报。
- API Key 用 Android Keystore 的 AES-GCM 加密后存本机；参考录音存在 App 私有目录，都不外传。
- 没有 Key 时也能用免费 TTS——只是音色是固定的真人声，不是你的声音。

## 与上游仓库的差异

| 上游 | 本项目 |
| --- | --- |
| 激活码、lastudio 云端题库、上传、远程配置 | 无（服务器已失效，也不再依赖） |
| 原生解析库 `libresolver.so`（含完整性/联网校验） | 不用，改为纯 Java 解析器 |
| `INTERNET` 权限 + Retrofit/okhttp | 只有云端模式用网络，直接用 `HttpURLConnection` |
| Compose + 多模块 + 依赖注入 | 单模块 Java + 系统控件，仅打包 Shizuku API 与 zip4j |
| 云端合并整卷、导出 | 本地/云端阅读 + 复制答案 |
| 自动完成（含拟真扣分、TTS 作答音频、讯飞 ISE 评测） | 自动完成（静音占位音频 + 满分上报） |

## 构建

`build.sh` 使用本仓库外部的工具链目录 `.toolchain/`（aarch64 环境）：

```
.toolchain/
├── termux/                        # Termux 版工具（二进制是 Android/bionic aarch64）
│   ├── bin/aapt2  bin/zipalign
│   └── lib/jvm/java-17-openjdk/   # Termux 的 OpenJDK 17
└── sdk/
    ├── lib/d8.jar  lib/apksigner.jar   # Android build-tools 34
    └── platform/android.jar            # Android 34（platform-34-ext7）
```

来源：Termux 镜像的 `aapt2`/`openjdk-17` 包、Google `dl.google.com` 的 build-tools 34 与 platform-34。
在 x86 电脑上构建时，换成本机的 JDK 17 + Android SDK（build-tools 34）即可，脚本里只用到
`aapt2`、`javac`、`d8`、`zipalign`、`apksigner` 这几个命令。

```bash
./build.sh          # 产出 dist/ETS100-answer-offline-1.4.0.apk
```

脚本流程：`aapt2 compile/link` → `javac`（`-source 8 -bootclasspath android.jar`）→ `d8` →
`zipalign` → `apksigner`（自签名，密钥在 `keystore.jks`，口令 `ets100offline`）。

直接安装：`dist/ETS100-answer-offline-1.4.0.apk`（minSdk 26）。

## 使用步骤

本地：

1. 安装 Shizuku 并启动服务（无线调试或 ADB），保持后台运行。
2. 打开本应用 → 「授权 Shizuku」→ 在 Shizuku 弹窗选择“允许”。
3. 在 e听说 里打开一次听力作业，等它下载完成。
4. 回到本应用 →「扫描本地试卷」→ 点开某套试卷看答案（长按题目可复制）。

云端：

1. 首页点「云端读取」→ 输入手机号 + 密码 → 确认“顶号”提示后登录。
2. 点「刷新作业列表」→ 点某个作业 → 自动下载、解压、解析 → 打开答案。
3. 解析过的作业会缓存在 App 缓存目录，之后不联网也能看；「清理缓存」可删除。

## 目录

```
src/com/fuckets100/offline/
  MainActivity.java    首页：Shizuku 状态、扫描、试卷列表、云端入口
  DetailActivity.java  详情：大题 / 题目 / 选项 / 答案 / 原文（本地与云端共用）
  CloudActivity.java   云端：登录、作业列表、下载解压、进度
  CloudApi.java        e听说 官方接口：签名、登录、作业列表、下载
  CloudAuth.java       机器码 / token / parent_id 的本机存储
  CloudZip.java        ZIP 尾部密码推导 + zip4j 解压
  AutoComplete.java    自动完成：官方接口编排（checkstart/info/sync/report）
  AutoScore.java       评分档案 + 官方评分 XML
  ShizukuShell.java    IShizukuService.newProcess 执行 sh
  ShellSource.java     用 sh 列目录、批量读 content.json/info.json/res.json
  DirectSource.java    直读文件的降级实现
  Scanner.java         扫描、按时间分组、加载一套试卷
  Parser.java          content.json 解析（题型/地区/模板/题号/清洗）
  App.java / BuildInfo.java  崩溃记录与诊断信息
  WavRecorder.java     16kHz WAV 录音（逐题作答音频）
  Recordings.java      逐题录音的本地存储
  CloudSession.java    token 失效时自动重登
  Secret.java          Keystore AES-GCM 加密保存密码
  models…              Paper / Section / Question / Option
```

## 说明

仅用于个人学习交流：读取的是你自己账号下、或本机已下载的练习资源，不修改 e听说 的任何数据，
不向第三方服务器上传任何内容。本机没有下载过、账号里也没有的作业，应用不会凭空得到答案。
