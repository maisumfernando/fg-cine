package com.fgcine.core.pipeline.gl

/**
 * O retrato na GPU, em passos. As imagens intermediárias ficam em pé e com a primeira linha embaixo, como o visor; a máscara
 * e a distância chegam da CPU com a primeira linha em cima.
 *
 * 1. [STATS] e [COEFFICIENTS]: a borda da máscara, que vem pequena, cola na borda da imagem (filtro guiado, He e Sun, 2015).
 * 2. [LAYER]: separa a pessoa e o fundo em duas camadas, com o quanto cada ponto pertence a elas.
 * 3. [BOKEH] e [FILL]: o fundo espalhado em discos, como numa lente aberta, em luz linear e com o raio pela distância.
 * 4. [COMPOSE]: a pessoa por cima, com a cor dela limpa do fundo antigo nas bordas e no cabelo.
 */
internal object PortraitShaders {
    private const val HEAD = """
        precision highp float;
        in vec2 vTex;
        in vec2 vOut;
        float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
        vec3 toLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }
        vec3 toScreen(vec3 c) { return pow(clamp(c, 0.0, 1.0), vec3(1.0 / 2.2)); }
    """

    /** A imagem em cinza, com a média da área de cada ponto. */
    const val GRAY = "#version 300 es\n$HEAD" + """
        uniform sampler2D uTex;
        out vec4 color;
        void main() { color = vec4(vec3(luma(texture(uTex, vTex).rgb)), 1.0); }"""

    /** A imagem como está, só que do tamanho do alvo. */
    const val COPY = "#version 300 es\n$HEAD" + """
        uniform sampler2D uTex;
        out vec4 color;
        void main() { color = texture(uTex, vTex); }"""

    /**
     * O recorte levado até o quadro de agora: cada ponto busca o valor onde ele estava quando o recorte foi feito. A imagem
     * continua com a primeira linha em cima.
     */
    const val CARRY = "#version 300 es\n$HEAD" + """
        uniform sampler2D uTex;
        uniform sampler2D uMotion;
        uniform vec2 uEdge;
        out vec4 color;
        void main() {
            // Os centros do primeiro e do último bloco do movimento não ficam na borda da imagem.
            vec2 at = (vOut - uEdge.x) / (1.0 - 2.0 * uEdge.x) * (uEdge.y - 1.0) / uEdge.y + 0.5 / uEdge.y;
            color = texture(uTex, vOut + texture(uMotion, at).rg);
        }"""

    /** Os produtos que o filtro guiado precisa somar em volta de cada ponto: cor, máscara e as combinações das duas. */
    const val STATS = "#version 300 es\n$HEAD" + """
        uniform sampler2D uImage;
        uniform sampler2D uMask;
        layout(location = 0) out vec4 o0;
        layout(location = 1) out vec4 o1;
        layout(location = 2) out vec4 o2;
        layout(location = 3) out vec4 o3;
        void main() {
            // Contados a partir do meio: números menores cabem melhor na precisão da textura.
            vec3 c = texture(uImage, vOut).rgb - 0.5;
            float p = texture(uMask, vec2(vOut.x, 1.0 - vOut.y)).r - 0.5;
            o0 = vec4(c, p);
            o1 = vec4(c.r * c.r, c.r * c.g, c.r * c.b, c.g * c.g);
            o2 = vec4(c.g * c.b, c.b * c.b, c.r * p, c.g * p);
            o3 = vec4(c.b * p, 0.0, 0.0, 1.0);
        }"""

    /** A média em volta, numa direção, de quatro imagens de uma vez. */
    const val AROUND = "#version 300 es\n$HEAD" + """
        uniform sampler2D u0;
        uniform sampler2D u1;
        uniform sampler2D u2;
        uniform sampler2D u3;
        uniform vec2 uStep;
        uniform float uReach;
        layout(location = 0) out vec4 o0;
        layout(location = 1) out vec4 o1;
        layout(location = 2) out vec4 o2;
        layout(location = 3) out vec4 o3;
        void main() {
            o0 = vec4(0.0); o1 = vec4(0.0); o2 = vec4(0.0); o3 = vec4(0.0);
            float n = 2.0 * uReach + 1.0;
            for (float i = -uReach; i <= uReach; i += 1.0) {
                vec2 at = vOut + uStep * i;
                o0 += texture(u0, at); o1 += texture(u1, at); o2 += texture(u2, at); o3 += texture(u3, at);
            }
            o0 /= n; o1 /= n; o2 /= n; o3 /= n;
        }"""

    /** Em cada ponto, a conta que transforma a cor dali em "quanto é pessoa": rgb pesa a cor, a é o que se soma. */
    const val COEFFICIENTS = "#version 300 es\n$HEAD" + """
        uniform sampler2D u0;
        uniform sampler2D u1;
        uniform sampler2D u2;
        uniform sampler2D u3;
        uniform float uLoose;
        out vec4 color;
        void main() {
            vec4 m = texture(u0, vOut);
            vec4 a = texture(u1, vOut);
            vec4 b = texture(u2, vOut);
            vec3 i = m.rgb;
            vec3 cross0 = vec3(b.b, b.a, texture(u3, vOut).r) - i * m.a;
            float rr = a.r - i.r * i.r + uLoose;
            float rg = a.g - i.r * i.g;
            float rb = a.b - i.r * i.b;
            float gg = a.a - i.g * i.g + uLoose;
            float gb = b.r - i.g * i.b;
            float bb = b.g - i.b * i.b + uLoose;
            vec3 c0 = vec3(gg * bb - gb * gb, rb * gb - rg * bb, rg * gb - rb * gg);
            vec3 c1 = vec3(c0.y, rr * bb - rb * rb, rg * rb - rr * gb);
            vec3 c2 = vec3(c0.z, c1.z, rr * gg - rg * rg);
            float det = rr * c0.x + rg * c0.y + rb * c0.z;
            vec3 k = vec3(dot(c0, cross0), dot(c1, cross0), dot(c2, cross0)) / max(det, 1e-9);
            color = vec4(k, m.a - dot(k, i) + 0.5 - dot(k, vec3(0.5)));
        }"""

    /**
     * Quanto o ponto é pessoa: a conta do filtro guiado, que só pode escolher entre os valores que a máscara tem ali em volta.
     * Assim ela afina a borda, mas não inventa pessoa no fundo nem abre buraco na pessoa. Na máscara, r é o valor, g o menor e
     * b o maior dos vizinhos.
     */
    private const val SUBJECT = """
        float subjectAt(sampler2D coefficients, sampler2D mask, vec2 at, vec3 c) {
            vec4 k = texture(coefficients, at);
            vec3 near = texture(mask, vec2(at.x, 1.0 - at.y)).rgb;
            // Um a gigante avisa que esta GPU não fez o filtro: vale o recorte como veio.
            float guided = k.a > 5.0 ? near.r : clamp(dot(k.rgb, c) + k.a, 0.0, 1.0);
            return smoothstep(0.03, 0.97, clamp(mix(guided, near.r, 0.25), near.g, near.b));
        }
    """

    /**
     * Uma camada: a cor em luz linear, multiplicada pelo quanto o ponto pertence a ela, que vai junto no alfa. No fundo, os
     * pontos estourados valem mais do que o branco da tela: numa lente de verdade é a luz a mais deles que desenha as bolas.
     */
    fun layer(background: Boolean) = "#version 300 es\n$HEAD$SUBJECT" + """
        uniform sampler2D uImage;
        uniform sampler2D uMask;
        uniform sampler2D uCoefficients;
        uniform float uWide;
        out vec4 color;
        void main() {
            vec3 c = texture(uImage, vOut).rgb;
            float a = subjectAt(uCoefficients, uMask, vOut, c);
        """ + (
        if (background) {
            """
            float w = 1.0 - smoothstep(0.0, 0.5, a);
            vec3 light = toLinear(c);
            // Só brilhos pequenos (lâmpadas, reflexos): um céu ou uma parede branca não passam de branco.
            float around = luma(textureLod(uImage, vOut, uWide).rgb);
            light *= 1.0 + 6.0 * smoothstep(0.75, 0.98, luma(c)) * smoothstep(0.12, 0.45, luma(c) - around);
            color = vec4(light * w, w);
        }"""
        } else {
            """
            float w = smoothstep(0.6, 1.0, a);
            color = vec4(c * w, w);
        }"""
        }
        )

    /**
     * O disco da lente. Cada amostra entra se o disco dela alcança este ponto; as imagens reduzidas da camada cobrem o
     * espaço entre uma e outra. uSpread diz o raio de cada lugar, de 0 a 1.
     */
    const val BOKEH = "#version 300 es\n$HEAD" + """
        uniform sampler2D uLayer;
        uniform sampler2D uSpread;
        uniform vec2 uRadius;
        uniform float uTaps;
        uniform float uDetail;
        out vec4 color;
        float spread(vec2 at) { return texture(uSpread, vec2(at.x, 1.0 - at.y)).r; }
        void main() {
            float here = spread(vOut);
            vec4 sum = textureLod(uLayer, vOut, uDetail * here) * 0.5;
            float total = 0.5;
            for (float i = 0.0; i < uTaps; i += 1.0) {
                float r = sqrt((i + 0.5) / uTaps);
                float a = i * 2.3999632;
                vec2 at = vOut + vec2(cos(a), sin(a)) * r * uRadius;
                float there = spread(at);
                // O disco de quem está mais perto não invade quem está mais longe além do que o próprio lugar permite.
                float size = min(there, here * 1.15 + 0.02);
                float inside = clamp((size - r) * uTaps * 0.12 + 1.0, 0.0, 1.0);
                float edge = 1.0 + 0.35 * smoothstep(0.55, 1.0, r / max(size, 0.02));
                vec4 s = textureLod(uLayer, at, uDetail * size);
                float w = inside * edge / max(size * size, 0.01);
                sum += s * w;
                total += w;
            }
            color = sum / total;
        }"""

    /** Fecha os vãos entre as amostras com um disco pequeno, e devolve a cor da tela. Onde só havia pessoa, vale a cor de em volta. */
    const val FILL = "#version 300 es\n$HEAD" + """
        uniform sampler2D uLayer;
        uniform sampler2D uSpread;
        uniform vec2 uRadius;
        out vec4 color;
        void main() {
            float here = max(texture(uSpread, vec2(vOut.x, 1.0 - vOut.y)).r, 0.05);
            vec4 sum = texture(uLayer, vOut);
            for (float i = 0.0; i < 20.0; i += 1.0) {
                float r = sqrt((i + 0.5) / 20.0);
                float a = i * 2.3999632 + 0.7;
                sum += texture(uLayer, vOut + vec2(cos(a), sin(a)) * r * uRadius * here);
            }
            vec4 wide = textureLod(uLayer, vOut, 5.0) * 0.02 + textureLod(uLayer, vOut, 7.0) * 0.004;
            sum = sum / 21.0 + wide;
            color = vec4(toScreen(sum.rgb / max(sum.a, 1e-4)), 1.0);
        }"""

    /** Junta tudo. Entra no programa do quadro: c é a cor pura da câmera. */
    const val COMPOSE_INPUTS = """
            uniform sampler2D uSoft;
            uniform sampler2D uMask;
            uniform sampler2D uCoefficients;
            uniform sampler2D uSubject;
            uniform sampler2D uBehind;
            uniform float uGrain;
            uniform float uPresence;
    """
    const val COMPOSE_TOOLS = SUBJECT + """
        vec3 composePortrait(vec3 c, vec2 at) {
            float a = subjectAt(uCoefficients, uMask, at, c);
            vec3 soft = texture(uSoft, at).rgb;
            // Um pouco do grão da câmera volta ao fundo: liso demais, ele parece colado.
            float grain = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5;
            soft += grain * uGrain;
            if (a > 0.995) return c;
            // A cor da pessoa e a do fundo em volta deste ponto. Na borda, a câmera mistura as duas: tira-se a do fundo antigo.
            vec4 f = textureLod(uSubject, at, 2.0) + textureLod(uSubject, at, 4.0) * 0.1 + textureLod(uSubject, at, 6.0) * 0.005;
            vec4 b = textureLod(uBehind, at, 1.0) + textureLod(uBehind, at, 3.0) * 0.1 + textureLod(uBehind, at, 5.0) * 0.005;
            vec3 near = f.rgb / max(f.a, 1e-4);
            vec3 far = pow(clamp(b.rgb / max(b.a, 1e-4), 0.0, 1.0), vec3(1.0 / 2.2));
            vec3 own = clamp(near + a * (c - a * near - (1.0 - a) * far), 0.0, 1.0);
            own = mix(near, own, smoothstep(0.0, 1e-3, f.a) * step(1e-4, b.a));
            if (f.a < 1e-4) own = c;
            return mix(c, mix(soft, own, a), uPresence);
        }
    """
}
