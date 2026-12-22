# Licenças

Bibliotecas, fontes e modelos de código aberto no APK.

| Biblioteca | Uso | Licença |
|---|---|---|
| Kotlin, kotlinx.coroutines, kotlinx.serialization | Linguagem e bibliotecas base | Apache 2.0 |
| AndroidX (Core, Activity, Lifecycle) | Base do app Android | Apache 2.0 |
| Jetpack Compose (UI, Foundation, Material 3) | Interface | Apache 2.0 |
| AndroidX DataStore | Preferências | Apache 2.0 |
| Vosk para Android (`com.alphacephei:vosk-android` 0.3.75) | Reconhecimento de voz do teleprompter, offline | Apache 2.0 |
| JNA 5.18.1 (vem com o Vosk) | Ponte para a biblioteca nativa do Vosk | Apache 2.0 (o JNA também é oferecido sob LGPL 2.1; o app usa a opção Apache) |
| Modelo `vosk-model-small-pt-0.3` (Alpha Cephei) | Português falado, dentro do APK | Apache 2.0 (`modelos/vosk/LEIA-ME.txt`) |
| PdfBox-Android 2.0.27.0 (`com.tom-roush:pdfbox-android`) | Ler o texto de roteiros em PDF | Apache 2.0 |
| LiteRT 1.4.0 (Google, `com.google.ai.edge.litert:litert`) | Rodar os modelos de imagem no celular | Apache 2.0 |
| MODNet (Zhanghan Ke e outros), pesos `webcam` | Recorte da pessoa no retrato, dentro do APK | Apache 2.0 (`core/ml/README.md`) |
| MiDaS v2.1 small (Intel ISL) | Distância das coisas no retrato, dentro do APK | MIT (`core/ml/README.md`) |
| Modelos `selfie_segmentation`, `face_detection_full_range` e `face_landmark` do MediaPipe 0.8.9 (Google) | Corpo e rosto no retrato, e foto no sorriso, dentro do APK | Apache 2.0 (`core/ml/README.md`) |
| Inter | Fonte dos textos | SIL Open Font License 1.1 (`designsystem/fonts-licencas/OFL-inter.txt`) |
| JetBrains Mono | Fonte do tempo de gravação e das medidas | SIL Open Font License 1.1 (`designsystem/fonts-licencas/OFL-jetbrains.txt`) |

Os looks de cor embutidos foram feitos para o FG Cine, com nomes próprios. Nenhuma LUT de terceiros, nome ou logotipo de marca está incluído: tabelas `.cube` de outras fontes entram só por importação feita por quem usa o app. Nada depende dos serviços Google, e o reconhecimento de voz funciona sem internet.
