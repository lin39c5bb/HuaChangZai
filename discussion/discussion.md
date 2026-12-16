# 听伴 · 需求讨论

2026-12-15 · 第一轮讨论稿，仓库名 TingBan，应用名暂定「听伴」。

## 项目目标

听伴面向习惯说粤语、阅读有困难的长者。用户可以直接说出问题、听懂回答并接着追问。日常操作和出错后的重试都应能靠声音和熟悉的动作独立完成。

## 已明确的需求与偏好

- 使用 Android 手机，优先考虑粤语语音消息和拍照问答，也把实时通话纳入比较。
- 支持通过 API 自选模型，由家人首次配置，之后由长者独立使用。

## 第二轮补充的使用条件

- 试用时分别观察按住说话、拍照和从相册选图是否容易完成。
- 首版使用普通应用权限，出现设备管理需求后再评估 Device Owner。 [Android 设备策略](https://developer.android.com/reference/android/app/admin/DevicePolicyManager)

## 第一轮问题，部分已有回答

1. **用户最想用它做什么？** 请举一两件用户平时会请家人帮忙的事。比如陪用户聊天、读纸上的通知、看懂手机里收到的图片。后两件事分别涉及相机和手机里的内容，操作路径差别很大。
2. **用户平时怎么说，听什么最轻松？** 想了解用户常说的方言或口音、能否轻松听懂普通话，以及是否需要放慢语速。听懂用户说的话和让用户听懂回答可以分别选方案。
3. **用户已经会独立完成哪些手机操作？** 比如接电话、主动拨微信语音、按住发语音、拍照。尤其想知道用户最熟悉哪一种，以及哪一步经常要家人帮忙。

## 候选体验，待确认

先假设家人能在首次启动时帮忙填好 API 配置、处理系统权限，再试说一句，确认能听到回答。以后更换模型时，家人可以重新进入设置。

### 优先试用语音消息和直接拍照

固定放两个大按钮，分别用于说话和拍照。先让长者试「按住讲、松开发」和「点一下讲、再点一下发」，看用户更容易独立完成哪种。回复自动播放，点带秒数的语音气泡可以重听。

点相机后直接进入取景。拍清楚后先用粤语说出图中主要内容，长者可直接追问。相册用于已有照片。建议把追问与原图关联，换图后用两张不同日期的通知测试会不会答串。

### 可选的语音电话

1. 长者打开应用，点一下固定位置的大听筒图标，听见「我在听，您说」。
2. 用户直接说话。停顿一下想词时，AI 给用户留时间。说完后，AI 先用一两句口语回答。
3. 用户可以接着问，也可以在 AI 说话时插一句「慢点，再说一遍」。AI 停下来听用户说，随后放慢语速重复刚才的内容。
4. 用户点挂断图标，听见结束提示，应用停止收音。断网时，手机也能播出简短提示，告诉用户稍后怎么重试。

### 如果用户想让 AI 念一张通知

用户说「帮我看看这张纸」，应用用语音引导用户把镜头对准纸面。画面只拍到一半时，提示「手机拿远一点」。看清后先念用户关心的内容。用户接着问「那我几号去？」时，AI 能沿用刚才那张图。日期模糊时，请用户重新对准再读。

这个场景可以用来判断单张照片是否够用，还是需要持续看画面来帮用户对准。若用户主要想读微信里的图片，还要单独讨论用户如何把图片交给应用。

## 怎么判断第一版好不好用

建议家人示范一次，再请长者独立试用。观察用户能否找到入口、知道什么时候可以说话、听清回答、要求重说并挂断。隔天再试一次，记录用户在哪一步停下来等人帮忙。

选模型时，用用户实际会问的几句话比较效果。分别记录 AI 听成了什么、回答是否准确、说完后等多久才听到回音，以及用户能否听一遍就明白。这样能定位需要改进的是语音识别、模型回答还是语音播报。

## 同类产品与可复用项目

2026-12-15 查阅官方帮助、项目 README 和 GitHub 许可证信息，另抽查了 AI Assistant Android 的两处源码。以下为选型参考，尚未在手机上实测。

| 候选 | 已有能力 | 对听伴的价值与限制 |
| --- | --- | --- |
| [Maa](https://github.com/lazydevpro/nebius) · MIT | 面向长辈，一个大按钮发起请求，长按时钟进入家人设置，内置相机，断网可处理部分常用请求 | 适合参考首页和家人配置流程。黑客松项目，主打印地语和英语，使用 Nebius 上的指定模型 |
| [AI Assistant Android](https://github.com/souravanand001/ai-assistant-android) · MIT | Kotlin 安卓客户端，支持 OpenAI 兼容接口、免手持连续对话、打断播报、相机和屏幕取帧 | 优先评估代码复用。项目介绍的非英语输入流程会先译成英语，中文和方言需要单独验证 |
| [GPT 助手](https://github.com/Skythinker616/gpt-assistant-android) · GPL-3.0 | 按住音量键说话，自动朗读，支持多种语音服务、拍照、相册及 OpenAI 兼容接口 | 如果长者熟悉按住发微信语音，可先试这种交互。直接复用代码时需考虑 GPL 的分发条件 |
| [小智开源服务端](https://github.com/xinnan-tech/xiaozhi-esp32-server) · MIT | 可组合语音识别、语言模型、视觉模型和语音合成服务 | 适合家人愿意维护后台的情况。还需要适配安卓客户端，增加部署和维护工作 |
| [Gemini Live](https://support.google.com/gemini/answer/15274899?hl=zh-Hans&co=GENIE.Platform%3DAndroid) | 通话中可共享摄像头或屏幕，边看边聊 | 参考通话如何自然过渡到看东西。官方帮助未提供自选模型 API 的配置路径 |
| [Google Lookout](https://support.google.com/accessibility/android/answer/9031274?hl=zh-Hans) | 文档模式能实时指导用户拍全整页并朗读 | 参考怎样让用户靠听觉完成取景，尤其适合读通知的场景 |

### 哪些代码值得先验证

AI Assistant Android 的[语音状态机](https://github.com/souravanand001/ai-assistant-android/blob/main/app/src/main/java/com/app/assistant/speech/VoiceStateMachine.kt)会在检测到用户插话时调用停止播报，并在免手持模式下自动恢复倾听。[画面缓冲模块](https://github.com/souravanand001/ai-assistant-android/blob/main/app/src/main/java/com/app/assistant/camera/VisualBufferManager.kt)提供按说话开始时间选帧的方法。长者举着通知问话，问完就放下手机时，这个设计有机会保留用户提问时的画面。

建议用同一段对话判断是否值得沿用这个客户端。让长者说「帮我看看……这张纸上写的几号」，中途停顿，问完把纸放下，播报时再插话「慢点」。分别观察是否过早抢答、能否取到完整清晰的画面、日期是否读对、外放时能否听见插话。若主要问题出在中文识别，可先评估替换语音模块的成本。

## 第二轮选型建议（2026-12-15，文档与源码调研，待真机验证）

1. 先用测试手机比较[百炼粤语识别](https://help.aliyun.com/zh/model-studio/qwen-asr-api-reference)和本地 SenseVoice INT8。用同一组粤语录音检查日期、金额、否定词和家人称呼，记录松手到听见回答的时间。随后再用试用者本人的口音验证。
2. 由 [DeepSeek Flash](https://api-docs.deepseek.com/zh-cn/guides/vision/) 处理文字和照片。分别测试照读原文和用日常粤语解释，两种任务都要保留原图里的数字。先试听 [Azure 粤语音色](https://learn.microsoft.com/en-us/azure/ai-services/speech-service/language-support?tabs=tts) zh-HK-HiuMaanNeural 和 zh-HK-WanLungNeural，请长者判断是否自然、好懂。百炼具体音色与接口版本待核实。
3. [Kelivo 本地模型管理](https://github.com/Chevey339/kelivo/blob/master/lib/core/services/asr/sherpa_model_manager.dart)已有 SenseVoice INT8。可参考它的[云端识别](https://github.com/Chevey339/kelivo/blob/master/lib/core/services/asr/cloud_asr_service.dart)和[重播缓存](https://github.com/Chevey339/kelivo/blob/master/lib/core/services/tts/tts_replay_cache.dart)，验证断网重听已缓存回复。
4. 原生安卓方案参考 [RikkaHub 图片消息](https://github.com/rikkahub/rikkahub/blob/master/ai/src/main/java/me/rerere/ai/provider/providers/openai/OpenAIProvider.kt)和[千问语音播放](https://github.com/rikkahub/rikkahub/blob/master/speech/src/main/java/me/rerere/tts/provider/providers/QwenTTSProvider.kt)。后者对旧版 Qwen3 TTS 有版本检查，选模型时需核对具体接口。
5. [DSH Go 架构](https://github.com/ccch1mneyyy/dsh-Go/blob/HEAD/docs/architecture.md)包含 Android 本机 Ubuntu 和 Node 运行环境、远程连接和手机操控。首版语音和图片消息可直接调用 API。将来有明确的跨应用多步任务时，再评估引入 Agent。三个项目均为 AGPL-3.0，直接复用源码前需结合分发方式核对许可。

## 后续讨论

优先确认最常用的一件事和回复语言。再讨论是否需要跨会话记忆，以及语音和图片的发送与保留范围。
