import onnx,sys,numpy as np
from onnx import numpy_helper as nh, helper as oh
def limpa(src,L,dst):
    m=onnx.load(src); g=m.graph; g_in=[n for n in g.node if '/se_block/' in n.name]
    ini={i.name:nh.to_array(i) for i in g.initializer}
    mm=[n for n in g_in if n.op_type=='MatMul']; assert len(mm)==2
    gap=[n for n in g_in if n.op_type=='GlobalAveragePool'][0]; mul=[n for n in g_in if n.op_type=='Mul'][0]
    W=[ini[[x for x in n.input if x in ini][0]] for n in mm]; x=gap.input[0]; out=mul.output[0]
    novos=[oh.make_node('GlobalAveragePool',[x],['se_g'],'se_gap'),oh.make_node('Conv',['se_g','se_w1'],['se_a'],'se_c1',kernel_shape=[1,1]),oh.make_node('Relu',['se_a'],['se_b'],'se_r'),oh.make_node('Conv',['se_b','se_w2'],['se_c'],'se_c2',kernel_shape=[1,1]),oh.make_node('Sigmoid',['se_c'],['se_s'],'se_sg'),oh.make_node('Mul',[x,'se_s'],[out],'se_mul')]
    g.initializer.extend([nh.from_array(W[0].T[...,None,None].astype(np.float32).copy(),'se_w1'),nh.from_array(W[1].T[...,None,None].astype(np.float32).copy(),'se_w2')])
    k=min(i for i,n in enumerate(g.node) if n in g_in); resto=[n for n in g.node if n not in g_in]
    del g.node[:]; g.node.extend(resto[:k]+novos+resto[k:]); del g.value_info[:]
    for io in list(g.input)+list(g.output):
        d=io.type.tensor_type.shape.dim; v=[1,3 if io in list(g.input) else 1,L,L]
        for a,b in zip(d,v): a.ClearField('dim_param'); a.dim_value=b
    import onnxsim; m,ok=onnxsim.simplify(m); m=onnx.shape_inference.infer_shapes(m,strict_mode=True); onnx.save(m,dst); print(dst,ok,len(m.graph.node))
for n in ('photo','webcam'):
    for L in (192,256,320,384,512): limpa(f'fx_{n}{L}.onnx',L,f's_{n}{L}.onnx')
