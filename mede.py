import sys,time,numpy as np
try:
    from ai_edge_litert.interpreter import Interpreter; import ai_edge_litert; v='litert'
except ImportError:
    import tensorflow as tf; Interpreter=tf.lite.Interpreter; v='tf '+tf.__version__
for t in (2,4):
    i=Interpreter('q.tflite',num_threads=t); i.allocate_tensors(); a=i.get_input_details()[0]; x=np.random.rand(*a['shape']).astype(np.float32)*2-1; T=[]
    for k in range(25): i.set_tensor(a['index'],x); s=time.time(); i.invoke(); T.append((time.time()-s)*1000)
    print(f'@@ {sys.argv[1]} {v} {t}t {np.median(T[5:]):.1f} ms',flush=True)
