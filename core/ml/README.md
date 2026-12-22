# core/ml

O que o app reconhece na imagem, sem internet e sem mandar nada para fora do celular:

- `PersonMask`: onde está a pessoa, para desfocar o fundo do retrato. Junta três modelos: `recorte_256.tflite` ou
  `recorte_384.tflite` faz o contorno, e `pessoa.tflite` (o corpo) e `acha_rosto.tflite` (os rostos) conferem se nada da pessoa
  ficou de fora (`CutGuard`).
- `DistanceMap`: a que distância está cada coisa, para o fundo desfocar aos poucos (`distancia.tflite`).
- `SmileMeter`: quanto uma pessoa sorri, para a foto no sorriso (`rosto.tflite`).

## De onde vêm os modelos

| Arquivo | Origem | Licença |
|---|---|---|
| `recorte_256.tflite`, `recorte_384.tflite` | [MODNet](https://github.com/ZHKKKe/MODNet) (Zhanghan Ke e outros, AAAI 2022), pesos `webcam`, em ONNX por [yakhyo/modnet](https://github.com/yakhyo/modnet) | Apache 2.0 |
| `distancia.tflite` | [MiDaS](https://github.com/isl-org/MiDaS) v2.1 small (Intel ISL) | MIT |
| `pessoa.tflite` | `selfie_segmentation.tflite`, MediaPipe 0.8.9 (Google) | Apache 2.0 |
| `acha_rosto.tflite` | `face_detection_full_range.tflite`, MediaPipe 0.8.9 (Google) | Apache 2.0 |
| `rosto.tflite` | `face_landmark.tflite`, MediaPipe 0.8.9 (Google) | Apache 2.0 |

`acha_rosto.tflite` e `rosto.tflite` são os originais. Os outros foram modificados:

- `pessoa.tflite`: o original usa uma operação que só existe dentro do MediaPipe (`Convolution2DTransposeBias`), e o LiteRT comum
  não o abre. `ferramentas/conserta_retrato.py` a troca pela `TRANSPOSE_CONV`, que faz a mesma conta com os mesmos números.
- `recorte_*.tflite` e `distancia.tflite`: `ferramentas/prepara_retrato.py` fixa o tamanho da imagem e grava os números em 8 bits,
  para ocuparem menos e rodarem mais rápido.

O MODNet foi publicado com o artigo "MODNet: Real-Time Trimap-Free Portrait Matting via Objective Decomposition". O MiDaS, com
"Towards Robust Monocular Depth Estimation: Mixing Datasets for Zero-shot Cross-dataset Transfer".

O MiDaS pede que a licença dele acompanhe as cópias:

> MIT License
>
> Copyright (c) 2019 Intel ISL (Intel Intelligent Systems Lab)
>
> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files
> (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge,
> publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do
> so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
> MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE
> FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION
> WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
