s=open('bancada.py').read().split("from ai_edge_litert.interpreter import Interpreter")[0]
s=s.replace("(('webcam',192),('photo',256),('webcam',256),('photo',384))","(('webcam',256),)")
exec(s)
import shutil; shutil.copy('sp_webcam256/q.tflite','q.tflite')
