package com.fgcine.core.capabilities.model

/**
 * Todos os recursos da seção 8 em diante e o que cada um exige do aparelho.
 * É daqui que sai a lista "Disponível / Limitado / Indisponível" do relatório.
 */
object FeatureCatalog {

    fun evaluate(profile: DeviceProfile): List<FeatureVerdict> = all.map { it.evaluate(profile) }

    // ---------- Requisitos reutilizáveis ----------

    private fun req(capability: String, check: (DeviceProfile) -> FeatureRequirement.Result) =
        FeatureRequirement(capability, check)

    private val anyCamera = req("CAMERA_UTILIZAVEL") { p ->
        when {
            !p.cameraPermission -> no("A permissão de câmera não foi concedida.")
            p.cameras.any { it.usable } -> ok()
            else -> no("Nenhuma câmera entrega imagem colorida para outros apps.")
        }
    }

    private val backCamera = req("CAMERA_TRASEIRA") { p ->
        if (p.mainBack != null) ok() else no("Nenhuma câmera traseira foi liberada para outros apps.")
    }

    private val frontCamera = req("CAMERA_FRONTAL") { p ->
        if (p.mainFront != null) ok() else no("A câmera frontal não foi liberada para outros apps.")
    }

    /** LIMITED ou superior; aparelhos LEGACY recebem só o automático com looks (seção 3.2). */
    private val proHardware = req("NIVEL_LIMITED") { p ->
        val level = p.mainBack?.hardwareLevel
        when {
            level == null -> no("Sem câmera traseira.")
            level == "LEGACY" -> no("A câmera traseira é de nível LEGACY: só o modo automático com looks.")
            else -> ok()
        }
    }

    private val manualExposure = req("MANUAL_SENSOR") { p ->
        val cam = p.mainBack
        val test = cam?.tests?.manualExposure
        when {
            cam == null -> no("Sem câmera traseira.")
            test?.honored == true && cam.tests.manualIso.honored == false ->
                limited("O obturador funciona, mas o ISO manual não muda a imagem. ${cam.tests.manualIso.detail}")
            test?.honored == true && "MANUAL_SENSOR" !in cam.capabilities ->
                ok("Funcionou no teste, mesmo sem o aparelho anunciar. Fica na área Laboratório até ser testado em vídeo longo.")
            test?.honored == true -> ok("ISO e obturador manuais confirmados no teste.")
            test?.status == TestStatus.CAMERA_CAIU -> limited("Não deu para medir: a câmera do sistema caiu.")
            test?.status == TestStatus.OK && test.honored == false ->
                no("O aparelho aceita o pedido, mas a imagem não muda.")
            "MANUAL_SENSOR" in cam.capabilities -> limited("Anunciado pelo aparelho, sem confirmação no teste (${test?.status.label}).")
            else -> no("O aparelho não libera ISO e obturador manuais para outros apps.")
        }
    }

    private val manualFocus = req("FOCO_MANUAL") { p ->
        val cam = p.mainBack
        when {
            cam == null -> no("Sem câmera traseira.")
            "OFF" in cam.afModes && (cam.minFocusDistanceDiopters ?: 0f) > 0f -> ok()
            else -> no("O aparelho não libera controle da distância de foco.")
        }
    }

    private val gpuFloat = req("GPU_FP16") { p ->
        val s = p.system
        when {
            s.glEsMajor < 3 -> no("A GPU não tem OpenGL ES 3.")
            s.glFloatColorBuffer -> ok()
            else -> limited("A GPU não confirmou renderização em ponto flutuante; a cor é processada em 8 bits.")
        }
    }

    private val gpuCompute = req("GPU_ES31") { p ->
        val s = p.system
        when {
            s.glEsMajor > 3 || (s.glEsMajor == 3 && s.glEsMinor >= 1) -> ok()
            s.glEsMajor == 3 -> limited("OpenGL ES ${s.glEsMajor}.${s.glEsMinor}: efeitos de IA rodam mais devagar.")
            else -> no("A GPU não tem OpenGL ES 3.")
        }
    }

    private val gyroscope = req("GIROSCOPIO") { p ->
        val hz = p.system.gyroscopeMeasuredHz ?: p.system.gyroscopeMaxHz
        when {
            p.system.gyroscopeName == null -> no("O aparelho não tem giroscópio.")
            hz != null && hz >= 100 -> ok("Giroscópio a ${hz.toInt()} Hz.")
            else -> limited("Giroscópio abaixo de 100 Hz (${hz?.toInt()} Hz).")
        }
    }

    private val microphone = req("MICROFONE") { p ->
        when {
            !p.audio.permissionGranted -> no("A permissão de microfone não foi concedida.")
            p.audio.works(sampleRate = 48_000) -> ok()
            p.audio.works() -> limited("O microfone abre, mas não a 48 kHz.")
            else -> no("Não foi possível capturar áudio.")
        }
    }

    private fun softwareFeature(reason: String = "") = req("SOFTWARE") { ok(reason) }

    private fun encoderReq(mime: String, name: String) = req("ENCODER_$name") { p ->
        val hardware = p.hardwareEncodersFor(mime)
        when {
            hardware.isNotEmpty() -> ok(hardware.first().name)
            p.encodersFor(mime).isNotEmpty() -> limited("Só por software (${p.encodersFor(mime).first().name}): pesado e sem tempo real em 4K.")
            else -> no("O aparelho não tem codificador $name.")
        }
    }

    private val hevc10 = req("ENCODER_HEVC_10") { p ->
        val hardware = p.hardwareEncodersFor(Mime.HEVC).filter { it.supportsMain10 }
        val attempts = p.stress.filter { it.tenBitAttempt || it.encoders.firstOrNull()?.tenBit == true }
        val passed = attempts.firstOrNull { it.status == TestStatus.OK && it.encoders.isNotEmpty() }
        when {
            hardware.isEmpty() -> no("O codificador HEVC do aparelho não anuncia o perfil Main10.")
            passed != null -> ok("10 bits confirmados no teste de codificação (${passed.encoders.first().colorVariant}).")
            attempts.isNotEmpty() -> limited("Anunciado, mas não funcionou em nenhuma das ${attempts.size} formas testadas. Última: ${attempts.last().detail}")
            else -> limited("Anunciado, sem confirmação no teste de codificação.")
        }
    }

    private fun bitrateMode(mode: String) = req("BITRATE_$mode") { p ->
        val hardware = p.hardwareEncodersFor(Mime.HEVC) + p.hardwareEncodersFor(Mime.AVC)
        if (hardware.any { mode in it.bitrateModes }) ok() else no("O codificador do aparelho não anuncia o modo $mode.")
    }

    /** Taxa de quadros combinando teste real e a lista de modos do aparelho. */
    private fun videoCombo(label: String, width: Int, height: Int, fps: Int) = req("VIDEO_$label") { p ->
        val cam = p.mainBack ?: return@req no("Sem câmera traseira.")
        // Uma taxa que a câmera não anuncia nesse tamanho é testada com outros pedidos, e o nome do teste muda: vale o que passou.
        val test = cam.videoTest(label)
            ?: cam.tests.video.filter { it.width == width && it.height == height && it.targetFps == fps && it.sessionMode == "NORMAL" }.minByOrNull { it.status.ordinal }
        val maxFps = cam.maxFpsAt(width, height)
        val sizeReachesFps = maxFps == null || maxFps >= fps * 0.98
        val native = (cam.hasVideoSize(width, height) && cam.hasFixedRange(fps) && sizeReachesFps) || cam.hasHighSpeed(width, height, fps)
        when {
            test?.status == TestStatus.CAMERA_CAIU -> limited("Não deu para medir: a câmera do sistema caiu. ${test.detail}".trim())
            test?.status == TestStatus.OK -> ok("Medido: ${test.encodedFps?.fmt()} fps reais.")
            test?.status == TestStatus.LIMITADO -> limited("Medido: ${test.encodedFps?.fmt()} fps reais de $fps pedidos. ${test.detail}".trim())
            test?.status == TestStatus.FALHOU -> no("O aparelho anuncia, mas a gravação de teste falhou: ${test.detail}")
            native -> limited("Anunciado pelo aparelho, sem medição (${test?.status.label}).")
            cam.hasVideoSize(width, height) && !sizeReachesFps -> no("Nessa resolução o aparelho vai só até ${maxFps?.toInt()} fps para outros apps.")
            else -> no("O aparelho não oferece $label para outros apps.")
        }
    }

    private val native24 = req("VIDEO_24_NATIVO") { p ->
        val cam = p.mainBack ?: return@req no("Sem câmera traseira.")
        val fixed = cam.videoTest(LABEL_4K24)
        val manual = cam.videoTest(LABEL_4K24_MANUAL)
        when {
            fixed?.status == TestStatus.OK -> ok("24 fps nativos medidos: ${fixed.encodedFps?.fmt()} fps.")
            manual?.status == TestStatus.OK -> ok("24 fps por duração de quadro manual, medidos: ${manual.encodedFps?.fmt()} fps.")
            fixed?.status == TestStatus.LIMITADO -> limited("Medido: ${fixed.encodedFps?.fmt()} fps. ${fixed.detail}".trim())
            manual?.status == TestStatus.LIMITADO -> limited("Por duração de quadro manual, medido: ${manual.encodedFps?.fmt()} fps.")
            fixed?.status == TestStatus.FALHOU -> no("O aparelho anuncia, mas a gravação de teste falhou: ${fixed.detail}")
            cam.hasFixedRange(24) -> limited("Anunciado, sem medição.")
            else -> no("A lista de taxas do aparelho não tem 24 fps fixos.")
        }
    }

    private val decimated24 = req("VIDEO_24_DECIMACAO") { p ->
        val cam = p.mainBack ?: return@req no("Sem câmera traseira.")
        val fourK48 = cam.hasVideoSize(3840, 2160) && (cam.hasFixedRange(48) || cam.hasRangeUpTo(48))
        val fourK120 = cam.hasHighSpeed(3840, 2160, 120) || (cam.hasVideoSize(3840, 2160) && cam.hasFixedRange(120))
        val hd120 = cam.hasHighSpeed(1920, 1080, 120) || (cam.hasVideoSize(1920, 1080) && cam.hasFixedRange(120))
        when {
            fourK48 -> ok("Dá para capturar 4K a 48 fps e manter um quadro sim, outro não.")
            fourK120 -> ok("Dá para capturar 4K a 120 fps e manter 1 a cada 5.")
            hd120 -> limited("Só em 1080p: captura a 120 fps e mantém 1 a cada 5.")
            else -> no("Sem 48 nem 120 fps: 24 fps não sairia limpo. Use 25 ou 30 fps.")
        }
    }

    private val virtualNd = req("ND_VIRTUAL") { p ->
        val cam = p.mainBack ?: return@req no("Sem câmera traseira.")
        when {
            cam.hasHighSpeed(3840, 2160, 120) || (cam.hasVideoSize(3840, 2160) && cam.hasFixedRange(120)) -> ok("4K a 120 fps disponível para fazer a média de quadros.")
            cam.hasHighSpeed(1920, 1080, 120) || (cam.hasVideoSize(1920, 1080) && cam.hasFixedRange(120)) -> limited("Só em 1080p, a partir de captura a 120 fps.")
            else -> no("Exige captura a 120 fps, que o aparelho não oferece.")
        }
    }

    private val openGate = req("OPEN_GATE") { p ->
        val cam = p.mainBack ?: return@req no("Sem câmera traseira.")
        val best = cam.videoSizes.filter { it.is4x3 }.maxByOrNull { it.width * it.height }
        val encoderMaxHeight = p.hardwareEncodersFor(Mime.HEVC).maxOfOrNull { it.maxHeight } ?: 0
        when {
            best == null -> no("O aparelho não entrega 4:3 para gravação de vídeo.")
            best.height >= 2880 && encoderMaxHeight >= 2880 -> ok("4:3 até ${best}.")
            best.height >= 1440 -> limited("4:3 só até ${best}, ou limitado pelo codificador.")
            else -> limited("4:3 só até ${best}: pouca vantagem sobre o 16:9.")
        }
    }

    private val hlg = req("HLG10") { p ->
        val cam = p.mainBack ?: return@req no("Sem câmera traseira.")
        val test = cam.tests.tenBit
        when {
            p.system.sdkInt < 33 -> no("Perfis de 10 bits da câmera exigem Android 13; o aparelho informa API ${p.system.sdkInt}.")
            "HLG10" !in cam.dynamicRangeProfiles -> no("A câmera não anuncia HLG10 para outros apps.")
            test.honored == true -> ok(test.detail)
            test.status == TestStatus.OK && test.honored == false -> limited("A saída pedida em HLG não tem mais de 256 níveis: ${test.detail}")
            else -> limited("Anunciado, sem confirmação (${test.status.label}).")
        }
    }

    /** Nos relatórios reais, a taxa cai em degraus com o calor: 30, 27, 24 e 20 fps nos níveis 1 a 4. */
    private val thirtyFpsWhenWarm = req("30_FPS_MORNO") { p ->
        val warm = p.cameras.flatMap { it.tests.video }
            .filter { it.targetFps == 30 && (it.thermalStatus ?: 0) >= 2 && it.status == TestStatus.LIMITADO }
        val slowest = warm.filter { it.encodedFps != null }.minByOrNull { it.encodedFps ?: 0.0 }
        if (slowest != null) {
            limited("Com o aparelho quente (nível de calor ${slowest.thermalStatus}), os testes de 30 fps entregaram ${slowest.encodedFps?.fmt()} fps.")
        } else {
            ok()
        }
    }

    /** Dois codificadores em tempo real, medidos no teste de codificação. */
    private val dualEncoder = req("DOIS_ENCODERS") { p ->
        val dual = p.stressResult(StressLabels.DUAL)
        when (dual?.status) {
            TestStatus.OK -> ok("Dois codificadores mantiveram o tempo real no teste.")
            TestStatus.LIMITADO -> limited("Dois codificadores abrem, mas perderam quadros: ${dual.detail}")
            TestStatus.FALHOU -> no("O teste com dois codificadores falhou: ${dual.detail}")
            null, TestStatus.NAO_EXECUTADO -> limited("O teste com dois codificadores não foi executado.")
            else -> limited("Teste com dois codificadores: ${dual.status.label}. ${dual.detail}")
        }
    }

    private fun ispHonored(name: String, pick: (CameraFacts) -> IspTest, announced: (CameraFacts) -> Boolean) = req(name) { p ->
        val cam = p.mainBack ?: return@req no("Sem câmera traseira.")
        val test = pick(cam)
        when {
            test.honored == true -> ok(test.detail)
            test.status == TestStatus.OK && test.honored == false -> no("O aparelho aceita o pedido, mas ignora: ${test.detail}")
            test.status == TestStatus.NAO_SUPORTADO -> no(test.detail.ifBlank { "O aparelho não anuncia esse controle." })
            announced(cam) -> limited("Anunciado, sem confirmação (${test.status.label}). ${test.detail}".trim())
            else -> no("O aparelho não anuncia esse controle.")
        }
    }

    private val ispCurve = ispHonored(
        "TONEMAP_CURVE",
        { it.tests.tonemapCurve },
        { "CONTRAST_CURVE" in it.tonemapModes },
    )
    private val edgeOff = ispHonored("EDGE_OFF", { it.tests.edgeOff }, { "OFF" in it.edgeModes })
    private val nrOff = ispHonored("NR_OFF", { it.tests.noiseReductionOff }, { "OFF" in it.noiseReductionModes })
    private val wbMatrix = ispHonored(
        "WB_MATRIZ",
        { it.tests.manualWhiteBalance },
        { "OFF" in it.awbModes || "MANUAL_POST_PROCESSING" in it.capabilities },
    )

    private fun cameraList(name: String, pick: (CameraFacts) -> List<String>, wanted: String, label: String) = req(name) { p ->
        val cam = p.mainBack ?: return@req no("Sem câmera traseira.")
        if (wanted in pick(cam)) ok() else no("O aparelho não anuncia $label.")
    }

    private fun extension(name: String, label: String) = req("EXTENSAO_$name") { p ->
        when {
            p.system.sdkInt < 31 -> no("Extensões oficiais exigem Android 12.")
            p.cameras.any { it.usable && name in it.extensions } -> ok("Extensão oficial de $label disponível.")
            else -> no("Sem extensão oficial de $label.")
        }
    }

    private fun format(name: String, label: String) = req("FORMATO_$name") { p ->
        val cam = p.mainBack ?: return@req no("Sem câmera traseira.")
        if (cam.formats[name].orEmpty().isNotEmpty()) ok() else no("A câmera não entrega $label para outros apps.")
    }

    // ---------- Catálogo ----------

    private fun feature(id: String, section: String, name: String, vararg requirements: FeatureRequirement) =
        Feature(id, name, section, requirements.toList())

    val all: List<Feature> = listOf(
        // Seção 8: modos de captura
        feature("mode.photo", "8", "Modo Foto", anyCamera, format("JPEG", "JPEG")),
        feature("mode.video", "8", "Modo Vídeo", anyCamera, encoderReq(Mime.AVC, "H.264")),
        feature("mode.cine", "8", "Modo Cine (24 fps, 180°)", backCamera, proHardware, gpuFloat, req("CINE_24") { p ->
            val native = native24.evaluate(p)
            if (native.level != FeatureLevel.INDISPONIVEL) native else {
                val dec = decimated24.evaluate(p)
                if (dec.level == FeatureLevel.INDISPONIVEL) limited("Sem 24 fps limpos: o modo Cine usa 25 ou 30 fps.") else dec
            }
        }),
        feature("mode.pro_video", "8", "Modo Pro Vídeo", backCamera, proHardware, manualExposure),
        feature("mode.pro_photo", "8", "Modo Pro Foto", backCamera, proHardware, manualExposure),
        feature("mode.portrait", "8", "Modo Retrato (por IA no próprio app)", anyCamera, gpuCompute),
        feature("mode.talking_head", "8", "Modo Talking Head", anyCamera, microphone, gpuCompute),
        feature("mode.product_demo", "8", "Modo Demonstração de produto", backCamera, req("AF_REGIOES") { p ->
            val cam = p.mainBack
            when {
                cam == null -> no("Sem câmera traseira.")
                cam.maxRegionsAf > 0 -> ok()
                "AUTO" in cam.afModes -> limited("Sem foco por região: depende do foco automático do aparelho.")
                else -> no("Sem foco automático controlável.")
            }
        }),
        feature("mode.night", "8", "Modo Noite (empilhamento próprio)", anyCamera, format("YUV_420_888", "YUV")),
        feature("mode.slowmo", "8", "Modo Câmera lenta", backCamera, req("ALTA_VELOCIDADE") { p ->
            val cam = p.mainBack
            val best = cam?.highSpeed?.maxOfOrNull { it.fpsMax } ?: 0
            val normal = cam?.fpsRanges?.maxOfOrNull { it.max } ?: 0
            val measured = cam?.tests?.video.orEmpty().filter { it.targetFps >= 120 }
            val confirmed = measured.filter { it.status == TestStatus.OK }.maxOfOrNull { it.targetFps }
            when {
                measured.isNotEmpty() && confirmed == null -> limited("Anunciado até ${maxOf(best, normal)} fps, sem gravação confirmada no teste.")
                confirmed != null -> ok("Gravação confirmada a $confirmed fps; o aparelho anuncia até $best fps.")
                best >= 240 -> ok("Até $best fps.")
                best >= 120 || normal >= 120 -> limited("Até ${maxOf(best, normal)} fps.")
                else -> no("O aparelho não oferece sessão de alta velocidade para outros apps.")
            }
        }),
        feature("mode.timelapse", "8", "Modo Time-lapse", anyCamera, softwareFeature()),
        feature("mode.hyperlapse", "8", "Modo Hyperlapse (estabilizado por giroscópio)", anyCamera, gyroscope),
        feature("mode.long_exposure", "8", "Modo Exposição longa (empilhamento)", anyCamera, format("YUV_420_888", "YUV")),
        feature("mode.dual", "8", "Modo Dupla (frontal + traseira)", req("CAMERAS_CONCORRENTES") { p ->
            val back = p.cameras.filter { it.isBack }.map { it.id }.toSet()
            val front = p.cameras.filter { it.isFront }.map { it.id }.toSet()
            when {
                p.system.sdkInt < 30 -> no("Consulta de câmeras simultâneas exige Android 11.")
                p.concurrentCameraSets.any { set -> set.any { it in back } && set.any { it in front } } -> ok()
                else -> no("O aparelho não libera frontal e traseira ao mesmo tempo para outros apps.")
            }
        }),
        feature("mode.live", "8", "Modo Ao vivo (RTMP)", anyCamera, encoderReq(Mime.AVC, "H.264"), microphone),

        // Seção 9: vídeo
        feature("video.4k30", "9", "4K a 30 fps", videoCombo(LABEL_4K30, 3840, 2160, 30), thirtyFpsWhenWarm),
        feature("video.4k60", "9", "4K a 60 fps", videoCombo(LABEL_4K60, 3840, 2160, 60)),
        feature("video.24_native", "9", "24 fps nativos", native24),
        feature("video.24_decimated", "6", "24 fps por decimação", decimated24),
        feature("video.gpu_pipeline", "9", "4K30 pelo caminho real (câmera, GPU e codificador)", videoCombo(LABEL_4K30_GPU, 3840, 2160, 30)),
        feature("video.1080p60", "9", "1080p a 60 fps", videoCombo(LABEL_1080P60, 1920, 1080, 60)),
        feature("video.1080p120", "9", "1080p a 120 fps", videoCombo(LABEL_1080P120, 1920, 1080, 120)),
        feature("video.1080p240", "9", "1080p a 240 fps", videoCombo(LABEL_1080P240, 1920, 1080, 240)),
        feature("video.open_gate", "9", "Open gate 4:3", openGate),
        feature("video.hevc", "9", "Codec HEVC", encoderReq(Mime.HEVC, "HEVC")),
        feature("video.hevc10", "9", "HEVC 10 bits", hevc10),
        feature("video.h264", "9", "Codec H.264", encoderReq(Mime.AVC, "H.264")),
        feature("video.av1", "9", "Codec AV1", encoderReq(Mime.AV1, "AV1")),
        feature("video.apv", "9", "Codec APV", encoderReq(Mime.APV, "APV")),
        feature("video.vbr", "9", "Taxa de bits VBR", bitrateMode("VBR")),
        feature("video.cbr", "9", "Taxa de bits CBR", bitrateMode("CBR")),
        feature("video.cq", "9", "Qualidade constante (CQ)", bitrateMode("CQ")),
        feature("video.150mbps", "9", "4K30 a 150 Mbps sem perder quadros", req("STRESS_150") { p ->
            val single = p.stressResult(StressLabels.SINGLE)
            val encoder = single?.encoders?.firstOrNull()
            when (single?.status) {
                TestStatus.OK ->
                    if (encoder != null && encoder.configuredBitrateMbps < encoder.requestedBitrateMbps - 0.5) {
                        limited("O codificador do aparelho vai só até ${encoder.configuredBitrateMbps.toInt()} Mbps. Nessa taxa: ${single.detail}")
                    } else {
                        ok(single.detail)
                    }
                TestStatus.LIMITADO -> limited(single.detail)
                TestStatus.FALHOU -> no(single.detail)
                else -> limited("Teste não executado (${single?.status.label}).")
            }
        }),
        feature("video.hlg", "9", "HDR HLG", hlg),
        feature("video.dual", "9", "Gravação dupla (log + look, 16:9 + 9:16, proxy)", dualEncoder),
        feature("video.anamorphic", "9", "Proporções, barras e desanamorfização", gpuFloat),

        // Seção 10: cor
        feature("color.isp_log", "10", "Log dentro do ISP (curva de tom própria)", backCamera, ispCurve),
        feature("color.gpu_log", "10", "Log derivado na GPU", gpuFloat),
        feature("color.lut3d", "10", "LUT 3D e looks em FP16", gpuFloat),
        feature("color.edge_off", "10", "Desligar a nitidez artificial", backCamera, edgeOff),
        feature("color.nr_off", "10", "Desligar a redução de ruído", backCamera, nrOff),
        feature("color.look_studio", "10", "Look Studio com prévia ao vivo", anyCamera, gpuFloat),

        // Seção 11: exposição, foco e balanço de branco
        feature("exposure.manual", "11", "ISO e obturador manuais", backCamera, manualExposure),
        feature("exposure.ae_lock", "11", "Trava de exposição", req("AE_LOCK") { p ->
            if (p.mainBack?.aeLockAvailable == true) ok() else no("O aparelho não anuncia trava de exposição.")
        }),
        feature("exposure.metering", "11", "Medição por região e rosto", req("AE_REGIOES") { p ->
            if ((p.mainBack?.maxRegionsAe ?: 0) > 0) ok() else no("O aparelho não anuncia exposição por região.")
        }),
        feature("exposure.nd_virtual", "6", "ND virtual", virtualNd),
        feature("exposure.antiflicker", "11", "Anti-cintilação (60 Hz)", cameraList("ANTIBANDING_60", { it.antibandingModes }, "60HZ", "anti-cintilação de 60 Hz")),
        feature("focus.touch", "11", "Toque para focar", req("AF_REGIOES") { p ->
            if ((p.mainBack?.maxRegionsAf ?: 0) > 0) ok() else limited("Sem foco por região: só foco automático geral.")
        }),
        feature("focus.manual", "11", "Foco manual", manualFocus),
        feature("focus.rack", "11", "Puxada de foco", manualFocus),
        feature("focus.face", "11", "Foco no rosto", anyCamera, req("DETECCAO_ROSTO") { p ->
            if (p.cameras.any { c -> c.faceDetectModes.any { it != "OFF" } }) ok() else limited("Sem detecção pelo aparelho: o app usa modelo próprio, com mais carga.")
        }),
        feature("wb.kelvin", "11", "Balanço de branco por Kelvin e matiz", backCamera, req("WB_KELVIN") { p ->
            val isp = wbMatrix.evaluate(p)
            if (isp.level == FeatureLevel.INDISPONIVEL && p.mainBack?.awbLockAvailable == true && p.system.glEsMajor >= 3) {
                limited("O ISP ignora os ganhos manuais. Dá para corrigir na GPU com o balanço automático travado, sobre a imagem já processada.")
            } else {
                isp
            }
        }),
        feature("wb.presets", "11", "Predefinições de balanço de branco", req("AWB_MODOS") { p ->
            val modes = p.mainBack?.awbModes.orEmpty()
            when {
                modes.size >= 4 -> ok()
                modes.isNotEmpty() -> limited("Só ${modes.joinToString()}.")
                else -> no("Sem modos de balanço de branco.")
            }
        }),
        feature("wb.lock", "11", "Trava de balanço de branco", req("AWB_LOCK") { p ->
            if (p.mainBack?.awbLockAvailable == true) ok() else no("O aparelho não anuncia trava de balanço de branco.")
        }),

        // Seção 12: monitoramento (tudo na GPU, sobre cópia reduzida)
        feature("monitor.scopes", "12", "Histograma, forma de onda e vetorscópio", gpuFloat),
        feature("monitor.exposure", "12", "Zebra e falsa cor", gpuFloat),
        feature("monitor.focus", "12", "Focus peaking e lupa", gpuFloat),
        feature("monitor.grids", "12", "Grades e guias de proporção", softwareFeature()),
        feature("monitor.level", "12", "Nível do horizonte", req("ACELEROMETRO") { p ->
            if (p.system.accelerometerPresent) ok() else no("O aparelho não tem acelerômetro.")
        }),
        feature("monitor.audio", "12", "Medidores de áudio", microphone),

        // Seção 13: estabilização
        feature("stabilization.ois", "13", "Estabilização óptica (OIS)", cameraList("OIS", { it.opticalStabilization }, "ON", "estabilização óptica para outros apps")),
        feature("stabilization.eis", "13", "Estabilização eletrônica (EIS)", cameraList("EIS", { it.videoStabilization }, "ON", "estabilização eletrônica de vídeo")),
        feature("stabilization.gyro", "13", "Registro de giroscópio (Gyroflow)", gyroscope),
        feature("stabilization.post", "13", "Estabilização posterior e trava de horizonte", gyroscope, gpuFloat),
        feature("stabilization.ois_data", "13", "Dados de OIS", req("OIS_DATA") { p ->
            if ("ON" in p.mainBack?.oisDataModes.orEmpty()) ok() else no("O aparelho não entrega dados de OIS: a estabilização posterior usa só o giroscópio.")
        }),

        // Seção 14: áudio
        feature("audio.base", "14", "Áudio 48 kHz para AAC", microphone),
        feature("audio.direction", "14", "Escolha de microfone por direção", req("MIC_DIRECAO") { p ->
            when (p.audio.preferredDirectionAccepted) {
                true -> ok("O aparelho aceita o pedido; a diferença real só aparece ouvindo.")
                false -> no("O aparelho recusa o pedido de direção.")
                null -> limited("Não testado (sem permissão de microfone).")
            }
        }),
        feature("audio.unprocessed", "14", "Áudio cru (UNPROCESSED)", req("AUDIO_UNPROCESSED") { p ->
            when {
                p.audio.works(source = "UNPROCESSED") && p.audio.unprocessedProperty == true -> ok()
                p.audio.works(source = "UNPROCESSED") -> limited("Abre, mas o aparelho não garante áudio sem processamento.")
                else -> no("O aparelho não abre a fonte UNPROCESSED.")
            }
        }),
        feature("audio.24bit", "14", "Captura em 24 bits ou float", req("AUDIO_24") { p ->
            when {
                p.audio.works(encoding = "PCM_24") || p.audio.works(encoding = "PCM_FLOAT") -> ok()
                else -> no("Só captura em 16 bits.")
            }
        }),
        feature("audio.stereo", "14", "Captura estéreo", req("AUDIO_ESTEREO") { p ->
            if (p.audio.works(channels = 2)) ok() else no("Só captura mono.")
        }),
        feature("audio.wav", "14", "WAV separado", microphone),
        feature("audio.noise_realtime", "14", "Redução de ruído em tempo real (própria)", microphone, softwareFeature("RNNoise roda no próprio app.")),

        // Seção 15: retrato
        feature("portrait.realtime", "15", "Retrato em vídeo em tempo real", anyCamera, gpuCompute),
        feature("portrait.post", "15", "Retrato em qualidade máxima (depois de gravar)", gpuCompute),
        feature("portrait.extension", "15", "Extensão oficial de bokeh", extension("BOKEH", "bokeh")),

        // Seção 16: foto
        feature("photo.jpeg", "16", "JPEG", format("JPEG", "JPEG")),
        feature("photo.heif", "16", "HEIF", format("HEIC", "HEIF")),
        feature("photo.ultrahdr", "16", "Ultra HDR", req("JPEG_R") { p ->
            when {
                p.system.sdkInt < 34 -> no("Ultra HDR exige Android 14; o aparelho informa API ${p.system.sdkInt}.")
                p.mainBack?.formats?.get("JPEG_R").orEmpty().isNotEmpty() -> ok()
                else -> no("A câmera não entrega JPEG_R.")
            }
        }),
        feature("photo.raw", "16", "RAW (DNG)", req("RAW") { p ->
            val cam = p.mainBack
            when {
                cam == null -> no("Sem câmera traseira.")
                "RAW" in cam.capabilities && cam.formats["RAW_SENSOR"].orEmpty().isNotEmpty() -> ok()
                else -> no("A câmera não libera RAW para outros apps.")
            }
        }),
        feature("photo.high_res", "16", "Alta resolução do sensor", req("ALTA_RESOLUCAO") { p ->
            val cam = p.mainBack ?: return@req no("Sem câmera traseira.")
            val jpeg = cam.formats["JPEG"].orEmpty() + cam.highResolutionFormats["JPEG"].orEmpty()
            val best = jpeg.maxByOrNull { it.width * it.height }
            when {
                best == null -> no("Sem JPEG.")
                "ULTRA_HIGH_RESOLUTION_SENSOR" in cam.capabilities || best.megapixels >= 40 -> ok("Até $best (${best.megapixels.toInt()} MP).")
                else -> limited("Máximo liberado: $best (${best.megapixels.toInt()} MP).")
            }
        }),
        feature("photo.zsl", "16", "Captura sem atraso (ZSL)", req("ZSL") { p ->
            if (p.mainBack?.zslRequestKey == true) ok() else limited("Sem ZSL do sistema: o app mantém um buffer próprio, com mais memória.")
        }),
        feature("photo.hdr_extension", "16", "Extensão oficial de HDR", extension("HDR", "HDR")),
        feature("photo.night_extension", "16", "Extensão oficial de noite", extension("NIGHT", "noite")),
        feature("photo.hdr_own", "16", "HDR próprio (fusão na GPU)", anyCamera, gpuFloat),

        // Seção 17: teleprompter
        feature("teleprompter.voice", "17", "Teleprompter por voz (offline)", microphone, softwareFeature("O reconhecimento é embutido no app e não usa serviços Google.")),
        feature("teleprompter.cutout", "17", "Texto colado na câmera frontal", req("RECORTE_TELA") { p ->
            if (p.system.cutoutRects.isNotEmpty()) ok("Recorte: ${p.system.cutoutRects.joinToString()}.") else limited("O aparelho não informa o recorte da tela: a posição é ajustada à mão.")
        }),
        feature("teleprompter.during_recording", "17", "Teleprompter durante a gravação", microphone, anyCamera),
        feature("teleprompter.floating", "17", "Teleprompter flutuante", softwareFeature("Com outro app gravando, o modo Voz pode receber silêncio; aí vale o modo de velocidade.")),

        // Seções 18 e 19: ao vivo e remoto
        feature("live.rtmp", "18", "Transmissão RTMP", encoderReq(Mime.AVC, "H.264")),
        feature("live.record_while_streaming", "18", "Gravar enquanto transmite", dualEncoder),
        feature("remote.second_phone", "19", "Segundo celular e navegador", softwareFeature("Na mesma rede Wi-Fi.")),
        feature("remote.wifi_direct", "19", "Wi-Fi Direct", req("WIFI_DIRECT") { p ->
            if (p.system.wifiDirect) ok() else no("O aparelho não anuncia Wi-Fi Direct.")
        }),

        // Seção 20: galeria
        feature("gallery.base", "20", "Galeria e fila de pós-processamento", softwareFeature()),

        // Seção 21: arquivos e temperatura
        feature("storage.external", "21", "Gravar em SSD pela USB-C", req("USB_HOST") { p ->
            if (p.system.usbHost) ok("O desempenho depende do SSD; o app mede antes de gravar.") else limited("O aparelho não anuncia USB host.")
        }),
        feature("thermal.status", "21", "Margem térmica do sistema", req("TERMICA") { p ->
            when {
                p.system.thermalHeadroomAvailable -> ok()
                p.system.thermalStatusAvailable -> limited("Só o estado térmico, sem previsão de margem.")
                else -> no("O aparelho não informa o estado térmico.")
            }
        }),

        // Seção 6: áreas experimentais
        feature("unlock.physical_cameras", "6", "Lentes físicas pela câmera lógica", req("CAMERAS_FISICAS") { p ->
            val streams = p.cameras.flatMap { it.tests.physicalStreams }
            val logical = p.cameras.filter { it.isLogical }
            when {
                streams.any { it.status == TestStatus.OK } -> ok("Lentes físicas abertas: ${streams.filter { it.status == TestStatus.OK }.joinToString { it.physicalId }}.")
                logical.isEmpty() -> no("O aparelho não expõe câmera lógica para outros apps.")
                streams.isEmpty() || streams.any { it.status == TestStatus.CAMERA_CAIU || it.status == TestStatus.PULADO_TEMPO } ->
                    limited("Há câmera lógica, mas o teste das lentes físicas não terminou.")
                else -> no("Há câmera lógica, mas nenhuma lente física abriu no teste.")
            }
        }),
        feature("unlock.listed_lenses", "6", "Lentes traseiras como câmeras próprias", req("LENTES_LISTADAS") { p ->
            val backs = p.cameras.filter { it.isBack && it.usable && it.listed && !it.isLogical }
            val recorded = backs.filter { camera -> camera.tests.video.any { it.status == TestStatus.OK || it.status == TestStatus.LIMITADO } }
            fun describe(list: List<CameraFacts>) = list.joinToString { "${it.id} (${it.focalLengthsMm.firstOrNull()} mm)" }
            when {
                recorded.map { it.focalLengthsMm.firstOrNull() }.toSet().size >= 2 -> ok("Gravaram no teste: ${describe(recorded)}.")
                backs.map { it.focalLengthsMm.firstOrNull() }.toSet().size >= 2 -> limited("Listadas pelo aparelho, sem gravação confirmada: ${describe(backs)}.")
                else -> no("O aparelho não lista lentes traseiras separadas para outros apps.")
            }
        }),
        feature("unlock.zoom_switch", "6", "Troca de lente pelo zoom", req("ZOOM_RATIO") { p ->
            val cam = p.mainBack ?: return@req no("Sem câmera traseira.")
            val ids = cam.tests.zoomSteps.mapNotNull { it.activePhysicalId }.toSet()
            val focals = cam.tests.zoomSteps.mapNotNull { it.focalLengthMm }.toSet()
            when {
                ids.size > 1 || focals.size > 1 -> ok("Lentes usadas no teste de zoom: ${ids.ifEmpty { focals }.joinToString()}.")
                (cam.zoomRatioMax ?: 0f) > 1f -> limited("Há zoom até ${cam.zoomRatioMax}×, sem troca de lente confirmada no teste.")
                else -> no("Sem controle de zoom por razão.")
            }
        }),
        feature("unlock.hidden_cameras", "6", "Câmeras fora da lista oficial", req("IDS_OCULTOS") { p ->
            if (p.hiddenOpenableIds.isNotEmpty()) ok("IDs que abrem: ${p.hiddenOpenableIds.joinToString()}.") else no("Nenhum ID fora da lista abriu.")
        }),
        feature("unlock.huawei_sdk", "6", "Motor de câmera da Huawei", req("HUAWEI_ENGINE") { p ->
            val s = p.system
            when {
                s.huaweiEngineModes.isNotEmpty() -> ok("Modos lidos: ${s.huaweiEngineModes.joinToString()}.")
                s.huaweiEngineLibraries.isNotEmpty() -> limited("Biblioteca presente no sistema: ${s.huaweiEngineLibraries.joinToString()}. Os modos não puderam ser lidos sem o SDK.")
                s.huaweiCameraEngineClasses.isNotEmpty() -> limited("Classes presentes: ${s.huaweiCameraEngineClasses.joinToString()}. Os modos só podem ser lidos com o SDK no app.")
                s.huaweiCameraEnginePackages.isNotEmpty() -> limited("Pacotes presentes: ${s.huaweiCameraEnginePackages.joinToString()}. Os modos só podem ser lidos com o SDK no app.")
                else -> no("Motor de câmera da Huawei não encontrado no sistema.")
            }
        }),
    )

    const val LABEL_4K30 = "4K30"
    const val LABEL_4K30_GPU = "4K30 pela GPU"
    const val LABEL_1080P60 = "1080p60"
    const val LABEL_4K60 = "4K60"
    const val LABEL_4K24 = "4K24"
    const val LABEL_4K24_MANUAL = "4K24 (duração manual)"
    const val LABEL_1080P30 = "1080p30"
    const val LABEL_1080P120 = "1080p120"
    const val LABEL_1080P240 = "1080p240"

    private fun Double.fmt(): String = "%.1f".format(java.util.Locale.ROOT, this)
}
