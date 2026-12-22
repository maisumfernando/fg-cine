"""Prepara os modelos do retrato que vão no APK (core/ml/src/main/assets/modelos).

- recorte_256.tflite e recorte_384.tflite: MODNet (Ke e outros, AAAI 2022), pesos "webcam", Apache 2.0.
  Origem: https://github.com/ZHKKKe/MODNet, em ONNX por https://github.com/yakhyo/modnet (Apache 2.0).
- distancia.tflite: MiDaS v2.1 small (Intel ISL), MIT. Origem: https://github.com/isl-org/MiDaS, versão v2_1.

O MODNet é fixado num tamanho, o bloco que pesa os canais é reescrito com convoluções (a conta é a mesma) e os pesos passam para 8
bits. A 384 pontos, as convoluções por canal ficam em ponto flutuante: são poucas e é nelas que a borda perdia qualidade. As duas
redes guardam os números dentro do próprio arquivo, porque o TensorFlow Lite do Android não lê os guardados à parte.

pip install onnx onnxsim onnx2tf tensorflow tf-keras onnx-graphsurgeon sng4onnx psutil ai-edge-litert ai-edge-quantizer
"""
import pathlib, re, subprocess, sys, tempfile, urllib.request

import flatbuffers
import numpy as np
import onnx
import onnxsim
from ai_edge_litert import schema_py_generated as schema
from ai_edge_quantizer import qtyping, quantizer, recipe
from onnx import helper, numpy_helper

MODNET = "https://github.com/yakhyo/modnet/releases/download/weights/modnet_webcam.onnx"
MIDAS = "https://github.com/isl-org/MiDaS/releases/download/v2_1/model_opt.tflite"
DESTINO = pathlib.Path(__file__).parent.parent / "core/ml/src/main/assets/modelos"


def fixa(origem, lado, destino):
    modelo, _ = onnxsim.simplify(onnx.load(origem), overwrite_input_shapes={"input": [1, 3, lado, lado]})
    grafo = modelo.graph
    bloco = [n for n in grafo.node if "/se_block/" in n.name]
    pesos = {i.name: numpy_helper.to_array(i) for i in grafo.initializer}
    contas = [n for n in bloco if n.op_type == "MatMul"]
    entrada = next(n for n in bloco if n.op_type == "GlobalAveragePool").input[0]
    saida = next(n for n in bloco if n.op_type == "Mul").output[0]
    a, b = (pesos[next(x for x in n.input if x in pesos)].T[..., None, None].astype(np.float32).copy() for n in contas)
    grafo.initializer.extend([numpy_helper.from_array(a, "se_w1"), numpy_helper.from_array(b, "se_w2")])
    novos = [
        helper.make_node("GlobalAveragePool", [entrada], ["se_g"], "se_gap"),
        helper.make_node("Conv", ["se_g", "se_w1"], ["se_a"], "se_c1", kernel_shape=[1, 1]),
        helper.make_node("Relu", ["se_a"], ["se_b"], "se_r"),
        helper.make_node("Conv", ["se_b", "se_w2"], ["se_c"], "se_c2", kernel_shape=[1, 1]),
        helper.make_node("Sigmoid", ["se_c"], ["se_s"], "se_sg"),
        helper.make_node("Mul", [entrada, "se_s"], [saida], "se_mul"),
    ]
    lugar = min(i for i, n in enumerate(grafo.node) if n in bloco)
    resto = [n for n in grafo.node if n not in bloco]
    del grafo.node[:]
    grafo.node.extend(resto[:lugar] + novos + resto[lugar:])
    del grafo.value_info[:]
    for lista, canais in ((grafo.input, 3), (grafo.output, 1)):
        for dimensao, valor in zip(lista[0].type.tensor_type.shape.dim, (1, canais, lado, lado)):
            dimensao.ClearField("dim_param")
            dimensao.dim_value = valor
    modelo, certo = onnxsim.simplify(modelo)
    assert certo
    onnx.save(onnx.shape_inference.infer_shapes(modelo, strict_mode=True), destino)


def abre(arquivo):
    dados = pathlib.Path(arquivo).read_bytes()
    modelo = schema.ModelT.InitFromObj(schema.Model.GetRootAsModel(dados, 0))
    for pedaco in modelo.buffers:
        if pedaco.offset > 1:
            pedaco.data = np.frombuffer(dados[pedaco.offset:pedaco.offset + pedaco.size], np.uint8)
            pedaco.offset = pedaco.size = 0
    return modelo


def oito_bits(origem, destino, canais_em_flutuante=False):
    q = quantizer.Quantizer(str(origem))
    q.load_quantization_recipe(recipe.dynamic_wi8_afp32())
    if canais_em_flutuante:
        modelo = abre(origem)
        grafo = modelo.subgraphs[0]
        nomes = [grafo.tensors[o.outputs[0]].name.decode() for o in grafo.operators if modelo.operatorCodes[o.opcodeIndex].builtinCode == schema.BuiltinOperator.DEPTHWISE_CONV_2D]
        q.update_quantization_recipe(regex="(" + "|".join("^" + re.escape(n) + ";?$" for n in nomes) + ")", operation_name=qtyping.TFLOperationName.ALL_SUPPORTED, algorithm_key="no_quantize")
    with tempfile.NamedTemporaryFile(suffix=".tflite") as meio:
        q.quantize().export_model(meio.name, overwrite=True)
        modelo = abre(meio.name)
    b = flatbuffers.Builder(1 << 20)
    b.Finish(modelo.Pack(b), b"TFL3")
    destino.write_bytes(bytes(b.Output()))
    print(destino.name, round(destino.stat().st_size / 1e6, 1), "MB")


if __name__ == "__main__":
    pasta = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else tempfile.mkdtemp())
    for nome, endereco in (("modnet.onnx", MODNET), ("midas.tflite", MIDAS)):
        if not (pasta / nome).exists():
            urllib.request.urlretrieve(endereco, pasta / nome)
    for lado in (256, 384):
        fixa(pasta / "modnet.onnx", lado, pasta / f"m{lado}.onnx")
        subprocess.run(["onnx2tf", "-i", pasta / f"m{lado}.onnx", "-o", pasta / f"m{lado}"], check=True, capture_output=True)
        oito_bits(pasta / f"m{lado}" / f"m{lado}_float32.tflite", DESTINO / f"recorte_{lado}.tflite", canais_em_flutuante=lado == 384)
    oito_bits(pasta / "midas.tflite", DESTINO / "distancia.tflite")
