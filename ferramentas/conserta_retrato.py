#!/usr/bin/env python3
"""Troca a operação que só existe no MediaPipe (Convolution2DTransposeBias) pela TRANSPOSE_CONV do TensorFlow Lite.

O modelo selfie_segmentation do MediaPipe 0.8.9 não abre no TensorFlow Lite comum por causa dela. A conta é a mesma, com os
mesmos pesos: só muda quem a faz.

Precisa de: pip install ai-edge-litert numpy flatbuffers
Uso: conserta_retrato.py selfie_segmentation.tflite core/ml/src/main/assets/modelos/pessoa.tflite
"""
import sys
import numpy as np, flatbuffers
from ai_edge_litert import schema_py_generated as S
src=open(sys.argv[1],'rb').read()
m=S.ModelT.InitFromPackedBuf(src,0); g=m.subgraphs[0]
B=S.BuiltinOperator
def code(c): return max(c.builtinCode or 0,c.deprecatedBuiltinCode or 0)
custom=[i for i,c in enumerate(m.operatorCodes) if code(c)==B.CUSTOM and c.customCode==b'Convolution2DTransposeBias']
assert len(custom)==1
deq=[i for i,c in enumerate(m.operatorCodes) if code(c)==B.DEQUANTIZE]
at=[n for n,o in enumerate(g.operators) if o.opcodeIndex==custom[0]]; assert len(at)==1
op=g.operators[at[0]]
padding,sw,sh=np.frombuffer(bytes(op.customOptions),np.int32)
assert padding==1 and sw==2 and sh==2, (padding,sw,sh)
data,weights,bias=[int(i) for i in op.inputs]
maker={int(o.outputs[0]):n for n,o in enumerate(g.operators) if o.opcodeIndex in deq}
def constant(i):
    """Os números de um tensor que no original sai de um DEQUANTIZE de meia precisão."""
    raw=g.tensors[int(g.operators[maker[i]].inputs[0])]; assert raw.type==S.TensorType.FLOAT16
    return np.frombuffer(bytes(m.buffers[raw.buffer].data),np.float16).astype(np.float32).reshape(raw.shape)
def add(name,array,kind):
    b=S.BufferT(); b.data=np.frombuffer(array.tobytes(),np.uint8); m.buffers.append(b)
    t=S.TensorT(); t.name=name; t.shape=np.array(array.shape,np.int32); t.type=kind; t.buffer=len(m.buffers)-1
    g.tensors.append(t); return len(g.tensors)-1
out=g.tensors[int(op.outputs[0])]
print('pesos',constant(weights).ravel()[:4],'viés',constant(bias))
w=add(b'segment/Kernel_float',constant(weights),S.TensorType.FLOAT32)
b=add(b'segment/Bias_float',constant(bias),S.TensorType.FLOAT32)
s=add(b'segment/output_shape',np.array(out.shape,np.int32),S.TensorType.INT32)
c=m.operatorCodes[custom[0]]
c.builtinCode=B.TRANSPOSE_CONV; c.deprecatedBuiltinCode=B.TRANSPOSE_CONV; c.customCode=None; c.version=3
o=S.TransposeConvOptionsT(); o.padding=S.Padding.SAME; o.strideW=2; o.strideH=2; o.fusedActivationFunction=S.ActivationFunctionType.NONE
op.inputs=np.array([s,w,data,b],np.int32)
op.customOptions=None; op.builtinOptionsType=S.BuiltinOptions.TransposeConvOptions; op.builtinOptions=o
# As duas conversões de meia precisão que só serviam à operação antiga saem.
drop={maker[weights],maker[bias]}
g.operators=[x for n,x in enumerate(g.operators) if n not in drop]
fb=flatbuffers.Builder(len(src)+4096)
fb.Finish(m.Pack(fb),b'TFL3')
open(sys.argv[2],'wb').write(bytes(fb.Output()))
