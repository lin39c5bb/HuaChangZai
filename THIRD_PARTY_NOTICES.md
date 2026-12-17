# 话常在 · 上游许可与致谢

本文记录第三方软件、数据和设计参考的来源。各项上游条款适用于相应的材料。听伴原创代码采用 PolyForm Noncommercial License 1.0.0。 [项目许可证](LICENSE)

## 随应用使用的开源组件

下表依据 Android 应用的 `releaseRuntimeClasspath` 整理，核对日期为 2026 年 12 月 16 日。下列组件采用 Apache License 2.0，版权归各自的作者和贡献者所有。

| 上游项目 | 本版使用的组件与版本 | 用途 |
| --- | --- | --- |
| [AndroidX / Android Open Source Project](https://android.googlesource.com/platform/frameworks/support/) | Compose BOM 2024.10.01、Compose UI 1.7.5、Material 3 1.3.1、Activity Compose 1.9.3、Lifecycle 2.8.7、Core KTX 1.15.0 等 | 界面、生命周期、状态保存、权限与系统集成 |
| [Kotlin / JetBrains](https://github.com/JetBrains/kotlin) | Kotlin 标准库 2.0.21 | Kotlin 运行时支持 |
| [kotlinx.coroutines / JetBrains](https://github.com/Kotlin/kotlinx.coroutines) | Core、Android 1.9.0 | 协程和异步任务 |
| [JetBrains Java Annotations](https://github.com/JetBrains/java-annotations) | annotations 23.0.0 | 类型注解 |
| [Guava / Google](https://github.com/google/guava) | listenablefuture 1.0 | AndroidX 间接依赖的异步接口 |

完整清单按 Gradle 解析后的模块列出，包含版本约束、平台模块和传递依赖。APK 的 `assets/third_party/` 目录随附清单和许可全文。分发这些组件时应随附许可、保留适用的版权和归属声明，并对修改过的上游文件作显著说明。[版本清单](app/src/main/assets/third_party/dependencies.txt) · [Apache License 2.0 全文](app/src/main/assets/third_party/Apache-2.0.txt) · [上游原文](https://www.apache.org/licenses/LICENSE-2.0)

## 语音通话

- [Silero VAD v6.2](https://github.com/snakers4/silero-vad/tree/v6.2) 提供端侧人声检测模型，采用 [MIT 许可](app/src/main/assets/third_party/Silero.txt)。
- [Smart Turn v3.2 CPU](https://huggingface.co/pipecat-ai/smart-turn-v3) 提供语义判停模型，采用 [BSD 2-Clause 许可](app/src/main/assets/third_party/SmartTurn.txt)。
- [ONNX Runtime Android 1.22.0](https://github.com/microsoft/onnxruntime/tree/v1.22.0) 用于本地推理，采用 [MIT 许可](app/src/main/assets/third_party/ORT.txt)。
- 通话交互参考 [dsh-Go](https://github.com/ccch1mneyyy/dsh-Go)，通话控制和音频处理由话常在独立实现。
- 内置提示音使用阿里云百炼 CosyVoice v3 Flash 的龙小淳和龙嘉欣合成。[音色说明](https://help.aliyun.com/zh/model-studio/cosyvoice-voice-list)

## 天气与地名数据

- 天气数据由 [Open-Meteo](https://open-meteo.com/) 提供，采用 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。听伴将天气代码转换为中文描述，选取温度、降雨概率等字段，结合用户问题生成粤语答复。展示预报时应在数据旁保留指向 Open-Meteo 的署名链接。[署名要求](https://open-meteo.com/en/licence)
- 城市名及坐标来自 [GeoNames](https://www.geonames.org/)，采用 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。听伴通过 Open-Meteo 地理编码接口按城市名和省份筛选地点。[地名数据说明](https://download.geonames.org/export/dump/readme.txt) · [地理编码接口](https://open-meteo.com/en/docs/geocoding-api)

**服务使用条件**　当前配置使用 Open-Meteo 免费公共接口，仅供非商业用途，并受请求额度限制。商业部署需另行安排符合条款的接口或自托管服务。[Open-Meteo 服务条款](https://open-meteo.com/en/terms)

## 设计参考

以下项目为听伴的 Kotlin 实现提供了设计参考。表中列出各上游仓库自己的许可证。当前 Gradle 运行时依赖清单中没有这三个项目。

| 项目 | 参考内容 | 上游许可证 |
| --- | --- | --- |
| [OpenAI Codex](https://github.com/openai/codex) | 分阶段提取、整合长期记忆和压缩对话 | [Apache-2.0](https://github.com/openai/codex/blob/main/LICENSE) |
| [Kelivo](https://github.com/Chevey339/kelivo) | 历史压缩、在用户消息末尾附加时间、语音重播与工具组织 | [GNU AGPL v3](https://github.com/Chevey339/kelivo/blob/master/LICENSE) |
| [RikkaHub](https://github.com/rikkahub/rikkahub) | 多服务配置和长期记忆方案调研 | [GNU AGPL v3](https://github.com/rikkahub/rikkahub/blob/master/LICENSE) |

## 在线模型服务

听伴通过 HTTP 接口访问用户配置的 DeepSeek、阿里云百炼、Azure Speech 或其他兼容服务。使用这些服务时，计费、数据处理及语音使用权限以所选服务商及账号对应的条款为准。

官方 API 预设参考 Kelivo 和 RikkaHub 的供应商清单，听伴使用现有 Chat Completions 接口访问所选服务。Gemini 和 MiniMax 的预设采用各自官方文档列出的兼容地址。 [Kelivo](https://github.com/Chevey339/kelivo/blob/f4d25d0593f196917a363644040993c1a71a8dfc/lib/core/providers/settings_provider.dart) · [RikkaHub](https://github.com/rikkahub/rikkahub/blob/52c54de5ddcb763e9ce342482d4084d549ff7249/app/src/main/java/me/rerere/rikkahub/data/datastore/DefaultProviders.kt) · [Gemini](https://ai.google.dev/gemini-api/docs/openai) · [MiniMax](https://platform.minimaxi.com/docs/api-reference/text-openai-api)
