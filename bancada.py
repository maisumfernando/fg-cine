import subprocess,urllib.request,os,time,numpy as np,onnx,onnxsim,glob,re,sys
sys.path.insert(0,'.')
base='https://github.com/yakhyo/modnet/releases/download/weights/'
for n in ('photographic','webcam'): urllib.request.urlretrieve(base+f'modnet_{n}.onnx',f'modnet_{"photo" if n[0]=="p" else n}.onnx')
src=open('limpa.py').read().split("for n in ('photo'")[0]; exec(src)
from ai_edge_litert import schema_py_generated as S
import flatbuffers
def marca(src,dst):
    R=open(src,'rb').read(); M=S.ModelT.InitFromObj(S.Model.GetRootAsModel(R,0))
    for z in M.buffers:
        if getattr(z,'offset',0)>1: z.data=np.frombuffer(R[z.offset:z.offset+z.size],np.uint8); z.offset=0; z.size=0
    b=S.BufferT(); b.data=np.frombuffer(b'fp16accfp16',np.uint8); M.buffers.append(b); x=S.MetadataT(); x.name=b'reduced_precision_support'; x.buffer=len(M.buffers)-1; M.metadata=(M.metadata or [])+[x]
    B=flatbuffers.Builder(1<<20); B.Finish(M.Pack(B),b'TFL3'); open(dst,'wb').write(bytes(B.Output()))
from ai_edge_quantizer import quantizer,recipe,qtyping
def meia(src,dst):
    q=quantizer.Quantizer(src); T=qtyping.TensorQuantizationConfig(num_bits=16,dtype=qtyping.TensorDataType.FLOAT)
    q.update_quantization_recipe(regex='.*',operation_name=qtyping.TFLOperationName.ALL_SUPPORTED,op_config=qtyping.OpQuantizationConfig(weight_tensor_config=T,compute_precision=qtyping.ComputePrecision.FLOAT),algorithm_key='float_casting')
    q.quantize().export_model(dst,overwrite=True)
fs=[]
for n,L in (('webcam',192),('photo',256),('webcam',256),('photo',384)):
    m,_=onnxsim.simplify(onnx.load(f'modnet_{n}.onnx'),overwrite_input_shapes={'input':[1,3,L,L]}); onnx.save(m,'t.onnx'); limpa('t.onnx',L,f's_{n}{L}.onnx')
    subprocess.run(['onnx2tf','-i',f's_{n}{L}.onnx','-o',f'sp_{n}{L}'],capture_output=True)
    a=f'sp_{n}{L}/s_{n}{L}_float32.tflite'; h=a.replace('float32','f16'); meia(a,h); marca(h,h.replace('.tflite','_meia.tflite'))
    q=quantizer.Quantizer(a); q.load_quantization_recipe(recipe.dynamic_wi8_afp32()); q.quantize().export_model(f'sp_{n}{L}/q.tflite',overwrite=True)
    fs+=[(a,L),(h.replace('.tflite','_meia.tflite'),L),(f'sp_{n}{L}/q.tflite',L)]
from ai_edge_litert.interpreter import Interpreter
import platform; print(platform.machine(),os.cpu_count()); print(subprocess.run("lscpu | grep -E 'Model name|MHz|Flags'",shell=True,capture_output=True,text=True).stdout)
rng=np.random.default_rng(1)
for t in (1,2,4):
    for f,L in fs+[('pessoa.tflite',256)]:
        if not os.path.exists(f): continue
        i=Interpreter(f,num_threads=t); i.allocate_tensors(); a=i.get_input_details()[0]; x=rng.random(a['shape'],np.float32)*2-1; T=[]
        for k in range(25): i.set_tensor(a['index'],x); s=time.time(); i.invoke(); T.append((time.time()-s)*1000)
        y=i.get_tensor(i.get_output_details()[0]['index']); print(f'@@ {t}t {f:44s} {np.median(T[5:]):6.1f} ms  media {y.mean():.4f}',flush=True)
