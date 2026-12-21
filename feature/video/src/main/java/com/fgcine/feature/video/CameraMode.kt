package com.fgcine.feature.video

/**
 * Os modos da câmera, na ordem do carrossel. O vídeo fica no meio: é para o que o app foi feito.
 * @param photo o disparador fotografa.
 */
enum class CameraMode(val label: String, val photo: Boolean) {
    LUZ("LUZ LONGA", true),
    NOITE("NOITE", true),
    RETRATO("RETRATO", true),
    FOTO("FOTO", true),
    VIDEO("VÍDEO", false),
    PROMPTER("PROMPTER", false),
    PRO("PRO", false),
    LENTA("LENTA", false),
    LAPSO("TIME-LAPSE", false),
    ;

    /** Modos em que a imagem passa pela GPU e aceita look, proporção e ferramentas no arquivo. */
    val acceptsLook: Boolean get() = this != LENTA

    companion object {
        fun of(name: String): CameraMode = entries.firstOrNull { it.name == name } ?: VIDEO
    }
}

/** O flash das fotos. A luz contínua do vídeo é só ligada ou desligada. */
enum class PhotoFlash(val label: String) {
    OFF("Desligado"),
    AUTO("Automático"),
    ON("Ligado"),
    TORCH("Luz contínua"),
}

/** Que tipo de rastro a luz longa desenha, com a exposição que combina com cada um. */
enum class LightScene(val label: String, val hint: String) {
    CARROS("Trânsito", "Os faróis viram riscos. Apoie o celular."),
    PINTURA("Pintar com luz", "Num lugar escuro, desenhe no ar com uma lanterna."),
    AGUA("Água e nuvens", "O que se mexe fica liso como seda. Apoie o celular."),
    ESTRELAS("Estrelas", "O céu gira e cada estrela deixa um risco. Deixe no tripé por alguns minutos."),
}
