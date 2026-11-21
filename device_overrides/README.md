# Ajustes por modelo

Um arquivo `<fabricante>_<modelo>.json`, em minúsculas, por aparelho (seção 3.1 da especificação). Ajustes
finos ficam aqui, nunca espalhados no código. Vêm das medições da sonda e entram no APK como assets.

- `tele_zoom_ratio`: zoom a partir do qual a câmera lógica passa a usar a teleobjetiva. Vale até a sonda rodar nesta instalação e medir de novo.
- `avisos_de_fps`: aviso mostrado ao escolher uma taxa de quadros que se mostrou instável neste modelo.
