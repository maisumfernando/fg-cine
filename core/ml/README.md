# core/ml

O que o app reconhece na imagem, sem internet e sem mandar nada para fora do celular:

- `PersonMask`: onde está a pessoa, para desfocar o fundo do retrato (`modelos/pessoa.tflite`).
- `SmileMeter`: quanto uma pessoa sorri, para a foto no sorriso (`modelos/rosto.tflite`).

Os dois modelos são do MediaPipe (Google), na versão 0.8.9, sob a Apache License 2.0:
`selfie_segmentation.tflite` e `face_landmark.tflite`.

O primeiro foi modificado. O original usa uma operação que só existe dentro do MediaPipe (`Convolution2DTransposeBias`), e o
TensorFlow Lite comum não o abre. `ferramentas/conserta_retrato.py` a troca pela `TRANSPOSE_CONV`, que faz a mesma conta com os
mesmos números.
