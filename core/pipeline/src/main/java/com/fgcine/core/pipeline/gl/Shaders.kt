package com.fgcine.core.pipeline.gl

/** Os programas da GPU. Os mesmos servem à imagem ao vivo e à foto pronta: o que se vê é o que sai. */
internal object Shaders {
    /** vTex: onde ler na imagem de origem. vOut: onde se está no quadro final, com a origem embaixo à esquerda. */
    const val VERTEX = """#version 300 es
        uniform mat4 uTransform;
        out vec2 vTex;
        out vec2 vOut;
        void main() {
            vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
            vOut = p;
            vTex = (uTransform * vec4(p, 0.0, 1.0)).xy;
            gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
        }"""

    private const val HEAD = """
        precision highp float;
        precision highp sampler3D;
        in vec2 vTex;
        in vec2 vOut;
        out vec4 color;
        float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
    """

    /** O que o quadro leva por cima da imagem pura. Cada combinação é um programa só com o que usa: menos conta por pixel. */
    enum class Feature { CAMERA, BALANCE, LUT, FLAT, PEAKING, ZEBRA, SOFT_BACKGROUND }

    fun frame(features: Set<Feature>): String = buildString {
        append("#version 300 es\n")
        if (Feature.CAMERA in features) append("#extension GL_OES_EGL_image_external_essl3 : require\n")
        features.forEach { append("#define ").append(it.name).append(" 1\n") }
        append(HEAD)
        // Escrito aqui, e não com #ifdef: há implementações do OpenGL que procuram o tipo da textura no texto sem olhar se
        // aquele trecho vale, e leriam a textura errada.
        append(if (Feature.CAMERA in features) "uniform samplerExternalOES uTex;\n" else "uniform sampler2D uTex;\n")
        append(
            """
            uniform vec2 uTexel;
            #ifdef BALANCE
            uniform vec3 uGain;
            #endif
            #ifdef LUT
            uniform sampler3D uLut;
            uniform float uLutStrength;
            uniform float uLutSize;
            #endif
            #ifdef SOFT_BACKGROUND
            uniform sampler2D uSoft;
            uniform sampler2D uMask;
            #endif
            void main() {
                vec3 c = texture(uTex, vTex).rgb;
                #ifdef SOFT_BACKGROUND
                float subject = smoothstep(0.35, 0.75, texture(uMask, vec2(vOut.x, 1.0 - vOut.y)).r);
                c = mix(texture(uSoft, vOut).rgb, c, subject);
                #endif
                #ifdef BALANCE
                vec3 linear = pow(max(c, vec3(0.0)), vec3(2.2)) * uGain;
                c = pow(min(linear, vec3(1.0)), vec3(1.0 / 2.2));
                #endif
                #ifdef LUT
                vec3 coord = clamp(c, 0.0, 1.0) * ((uLutSize - 1.0) / uLutSize) + 0.5 / uLutSize;
                c = mix(c, texture(uLut, coord).rgb, uLutStrength);
                #endif
                #ifdef FLAT
                // FG Flat: as mesmas contas de FlatLog (core:color).
                vec3 f = 0.06 + 0.88 * (log(1.0 + 8.0 * clamp(c, 0.0, 1.0)) / log(9.0));
                float y = luma(f);
                c = vec3(y) + (f - vec3(y)) * 0.85;
                #endif
                #ifdef PEAKING
                float dx = luma(texture(uTex, vTex + vec2(uTexel.x, 0.0)).rgb) - luma(texture(uTex, vTex - vec2(uTexel.x, 0.0)).rgb);
                float dy = luma(texture(uTex, vTex + vec2(0.0, uTexel.y)).rgb) - luma(texture(uTex, vTex - vec2(0.0, uTexel.y)).rgb);
                c = mix(c, vec3(1.0, 0.22, 0.2), smoothstep(0.14, 0.24, length(vec2(dx, dy))) * 0.9);
                #endif
                #ifdef ZEBRA
                if (luma(c) > 0.95) c = mix(c, vec3(step(6.0, mod(gl_FragCoord.x + gl_FragCoord.y, 12.0))), 0.75);
                #endif
                color = vec4(c, 1.0);
            }""",
        )
    }

    /** O mesmo programa para um alvo desenhado de cabeça para baixo: o que depende do lugar no quadro vira junto. */
    fun flipOutput(source: String): String = source.replace("vec2(vOut.x, 1.0 - vOut.y)", "vOut").replace("texture(uSoft, vOut)", "texture(uSoft, vec2(vOut.x, 1.0 - vOut.y))")

    /** Uma textura com transparência geral, para passar de uma imagem a outra. */
    const val FADE = "#version 300 es\n$HEAD" + """
        uniform sampler2D uTex;
        uniform float uAlpha;
        void main() { color = vec4(texture(uTex, vTex).rgb, uAlpha); }"""

    /** Desfoque largo e barato, para uma imagem que já é pequena. */
    const val SOFTEN = "#version 300 es\n$HEAD" + """
        uniform sampler2D uTex;
        uniform vec2 uStep;
        void main() {
            vec3 sum = texture(uTex, vTex).rgb * 0.227027;
            sum += (texture(uTex, vTex + uStep * 1.384615).rgb + texture(uTex, vTex - uStep * 1.384615).rgb) * 0.316216;
            sum += (texture(uTex, vTex + uStep * 3.230769).rgb + texture(uTex, vTex - uStep * 3.230769).rgb) * 0.070270;
            color = vec4(sum, 1.0);
        }"""

    /**
     * O fundo desfocado do retrato: amostras num disco, como a luz espalhada por uma lente aberta. Os pontos claros
     * pesam mais e viram bolinhas; a pessoa pesa pouco, para a cor dela não vazar em volta.
     */
    const val BOKEH = "#version 300 es\n$HEAD" + """
        uniform sampler2D uTex;
        uniform sampler2D uMask;
        uniform vec2 uRadius;
        uniform float uTaps;
        uniform float uGlow;
        void main() {
            vec3 sum = vec3(0.0);
            float total = 0.0;
            float turn = 6.2831853 * fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
            for (float i = 0.0; i < uTaps; i += 1.0) {
                float r = sqrt((i + 0.5) / uTaps);
                float a = i * 2.3999632 + turn;
                vec2 at = vOut + vec2(cos(a), sin(a)) * r * uRadius;
                vec3 c = texture(uTex, at).rgb;
                float subject = smoothstep(0.2, 0.7, texture(uMask, vec2(at.x, 1.0 - at.y)).r);
                float w = (1.0 - subject * 0.98) * (1.0 + uGlow * pow(luma(c), 5.0));
                sum += c * w;
                total += w;
            }
            color = vec4(sum / max(total, 0.0001), 1.0);
        }"""

    /**
     * A máscara do retrato vem pequena e mole. Aqui a borda dela cola na borda da pessoa: cada ponto ouve mais os
     * vizinhos de cor parecida.
     */
    const val REFINE_MASK = "#version 300 es\n$HEAD" + """
        uniform sampler2D uMask;
        uniform sampler2D uGuide;
        uniform vec2 uCell;
        void main() {
            vec2 here = vec2(vOut.x, 1.0 - vOut.y);
            vec3 c = texture(uGuide, here).rgb;
            float sum = 0.0;
            float total = 0.0;
            for (int y = -3; y <= 3; y++) {
                for (int x = -3; x <= 3; x++) {
                    vec2 o = vec2(float(x), float(y)) * uCell;
                    vec3 d = texture(uGuide, here + o).rgb - c;
                    float w = exp(-dot(d, d) * 90.0) * exp(-float(x * x + y * y) * 0.12);
                    sum += texture(uMask, vOut + vec2(o.x, -o.y)).r * w;
                    total += w;
                }
            }
            color = vec4(vec3(sum / total), 1.0);
        }"""

    /** Uma figura por cima da foto (data, texto), com a transparência dela. */
    const val STAMP = "#version 300 es\n$HEAD" + """
        uniform sampler2D uTex;
        void main() { color = texture(uTex, vTex); }"""

    /** Uma versão bem menor do quadro da câmera, com a média da área toda: o ruído some e só o desenho fica. */
    const val SHRINK = "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\n$HEAD" + """
        uniform samplerExternalOES uTex;
        uniform vec2 uCell;
        void main() {
            float sum = 0.0;
            for (int y = 0; y < 4; y++) {
                for (int x = 0; x < 4; x++) sum += luma(texture(uTex, vTex + (vec2(float(x), float(y)) - 1.5) * 0.25 * uCell).rgb);
            }
            color = vec4(vec3(sum / 16.0), 1.0);
        }"""

    /**
     * Junta um quadro à pilha da foto noturna. Onde ele difere da referência além do ruído (alguém passou), quase não
     * conta: é o que evita fantasmas.
     */
    const val STACK = "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\n$HEAD" + """
        uniform samplerExternalOES uTex;
        uniform sampler2D uReference;
        uniform vec2 uTexel;
        uniform vec4 uMove;
        uniform float uFirst;
        vec3 around(vec2 p) {
            vec3 s = texture(uTex, p).rgb * 2.0;
            s += texture(uTex, p + vec2(uTexel.x, uTexel.y) * 1.5).rgb + texture(uTex, p + vec2(-uTexel.x, uTexel.y) * 1.5).rgb;
            s += texture(uTex, p + vec2(uTexel.x, -uTexel.y) * 1.5).rgb + texture(uTex, p - vec2(uTexel.x, uTexel.y) * 1.5).rgb;
            return s / 6.0;
        }
        vec3 aroundReference(vec2 p) {
            vec3 s = texture(uReference, p).rgb * 2.0;
            s += texture(uReference, p + vec2(uTexel.x, uTexel.y) * 1.5).rgb + texture(uReference, p + vec2(-uTexel.x, uTexel.y) * 1.5).rgb;
            s += texture(uReference, p + vec2(uTexel.x, -uTexel.y) * 1.5).rgb + texture(uReference, p - vec2(uTexel.x, uTexel.y) * 1.5).rgb;
            return s / 6.0;
        }
        void main() {
            // uMove: quanto a mão andou (em frações da imagem), o seno do giro e a proporção da imagem.
            vec2 q = (vTex - 0.5) * vec2(uMove.w, 1.0);
            q = vec2(q.x - uMove.z * q.y, q.y + uMove.z * q.x) / vec2(uMove.w, 1.0) + 0.5 + uMove.xy;
            vec3 c = texture(uTex, q).rgb;
            float w = 1.0;
            if (uFirst < 0.5) {
                vec3 d = abs(around(q) - aroundReference(vTex));
                w = 1.0 - smoothstep(0.05, 0.14, max(d.r, max(d.g, d.b)));
                if (q.x < 0.0 || q.y < 0.0 || q.x > 1.0 || q.y > 1.0) w = 0.0;
            }
            color = vec4(c * w, w);
        }"""

    /** Da pilha à foto: a média, com as sombras levantadas sem lavar os pretos e um pouco de nitidez. */
    const val STACK_FINISH = "#version 300 es\n$HEAD" + """
        uniform sampler2D uTex;
        uniform vec2 uTexel;
        uniform float uLift;
        vec3 mean(vec2 p) { vec4 s = texture(uTex, p); return s.rgb / max(s.a, 0.001); }
        void main() {
            vec3 c = mean(vTex);
            vec3 soft = (mean(vTex + vec2(uTexel.x, 0.0)) + mean(vTex - vec2(uTexel.x, 0.0)) + mean(vTex + vec2(0.0, uTexel.y)) + mean(vTex - vec2(0.0, uTexel.y))) * 0.25;
            float y = max(luma(soft), 0.001);
            float lifted = y * (1.0 + uLift * pow(1.0 - y, 3.0) * smoothstep(0.0, 0.06, y));
            c = c * (lifted / y) + (c - soft) * 0.45;
            color = vec4(clamp(c, 0.0, 1.0), 1.0);
        }"""

    /** A média de uma pilha de quadros somados. */
    const val AVERAGE = "#version 300 es\n$HEAD" + """
        uniform sampler2D uTex;
        void main() { vec4 s = texture(uTex, vTex); color = vec4(s.rgb / max(s.a, 0.001), 1.0); }"""
}
