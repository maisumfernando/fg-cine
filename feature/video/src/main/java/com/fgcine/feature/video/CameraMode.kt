package com.fgcine.feature.video

/**
 * Os modos da câmera, na ordem do carrossel. O vídeo fica no meio: é para o que o app foi feito.
 * @param photo o disparador fotografa.
 */
enum class CameraMode(val label: String, val photo: Boolean) {
    LUZ("Luz longa", true),
    NOITE("Noite", true),
    RETRATO("Retrato", true),
    FOTO("Foto", true),
    VIDEO("Vídeo", false),
    PROMPTER("Teleprompter", false),
    PRO("Pro", false),
    LENTA("Lenta", false),
    LAPSO("Time-lapse", false),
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
    PINTURA("Pintura", "No escuro, desenhe no ar com uma lanterna."),
    AGUA("Água", "Água e nuvens ficam lisas. Apoie o celular."),
    ESTRELAS("Estrelas", "Cada estrela deixa um risco. Use um tripé."),
}
