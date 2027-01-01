# YAMNet (Google, Apache 2.0) de TFLite a ONNX, con el espectro calculado dentro a 44,1 kHz.
# Entra 'x' (441441 muestras en mono, 10 s) y sale 'y' [19, 13]: cuánto suena cada familia de instrumentos en cada medio segundo.
import tflite,numpy as np,onnx,sys
from onnx import helper as H,numpy_helper as h,TensorProto as TP
b=open(sys.argv[1],'rb').read();m=tflite.Model.GetRootAsModel(b,0);g=m.Subgraphs(0);DT={0:'f4',2:'i4',9:'i1',1:'f2',3:'u1'}
I=[];Ns=[]
def crudo(i):
    t=g.Tensors(int(i));return np.frombuffer(m.Buffers(t.Buffer()).DataAsNumpy().tobytes(),DT[t.Type()]).reshape(t.ShapeAsNumpy()),t.Quantization()
def flota(i):
    a,q=crudo(i)
    if a.dtype==np.dtype('f4') or q is None or q.ScaleLength()==0:return a.astype('f4')
    s=q.ScaleAsNumpy();z=q.ZeroPointAsNumpy();sh=[1]*a.ndim
    if len(s)>1:sh[q.QuantizedDimension()]=-1
    return ((a.astype('f8')-z.reshape(sh))*s.reshape(sh)).astype('f4')
def ini(n,a):I.append(h.from_array(a,n));return n
def medio(n,a):I.append(h.from_array(a.astype('f2'),n+'m'));return op('Cast',[n+'m'],n,to=TP.FLOAT)
def op(t,i,o,**k):Ns.append(H.make_node(t,i,[o],**k));return o
def peso(n,a): # 8 bits por canal
    s=np.maximum(np.abs(a).reshape(len(a),-1).max(1),1e-9)/127;q=np.round(a/s.reshape(-1,*[1]*(a.ndim-1))).astype('i1')
    return op('DequantizeLinear',[ini(n+'q',q),ini(n+'s',s.astype('f4')),ini(n+'z',np.zeros(len(a),'i1'))],n,axis=0)
V=1103;F=1000;t=np.arange(V)/44100;w=np.where(t<.025,.5-.5*np.cos(2*np.pi*t/.025),0);mel=flota(22);print('mel',mel.shape,'log +',flota(23)[:2],'ventana',flota(11)[[0,100,200]])
k=np.arange(257);a=2*np.pi*np.outer(t,k*31.25);e=w[:,None]/44100*16000
x=op('Gather',['x',ini('idx',(np.arange(F)[:,None]*441+np.arange(V)[None]).astype('i4'))],'fr',axis=0)
c=op('MatMul',[x,medio('C',np.cos(a)*e*64)],'c');s=op('MatMul',[x,medio('S',np.sin(a)*e*64)],'s')
z=op('Sqrt',[op('Add',[op('Mul',[c,c],'c2'),op('Mul',[s,s],'s2')],'p')],'mag')
z=op('Log',[op('Add',[op('MatMul',[z,ini('mel',mel.T.copy()/64)],'me'),ini('of',flota(23)[:1])],'m1')],'lm')
P=19;z=op('Gather',[z,ini('pi',(np.arange(P)[:,None]*50+np.arange(96)[None]).astype('i4'))],'pa',axis=0);z=op('Unsqueeze',[z,ini('ax',np.array([1],'i8'))],'e0')
acts=set()
for i in range(16,43):
    o=g.Operators(i);N={v:k for k,v in vars(tflite.BuiltinOperator).items() if isinstance(v,int)};code=m.OperatorCodes(o.OpcodeIndex());n=N[max(code.BuiltinCode(),code.DeprecatedBuiltinCode())]
    inp=o.InputsAsNumpy();W=flota(inp[1]);B=flota(inp[2]);opt=(tflite.Conv2DOptions if n=='CONV_2D' else tflite.DepthwiseConv2DOptions)();opt.Init(o.BuiltinOptions().Bytes,o.BuiltinOptions().Pos);acts.add(opt.FusedActivationFunction())
    dw=n!='CONV_2D';W=W.transpose(3,0,1,2) if dw else W.transpose(0,3,1,2);st=opt.StrideH();ks=W.shape[2]
    z=op('Conv',[z,peso(f'w{i}',W),ini(f'b{i}',B)],f'k{i}',strides=[st,st],auto_pad='SAME_UPPER',kernel_shape=[ks,ks],group=W.shape[0] if dw else 1);z=op('Relu',[z],f'r{i}')
z=op('ReduceMean',[z],'av',axes=[2,3],keepdims=0);z=op('Sigmoid',[op('Gemm',[z,peso('wf',flota(116)),ini('bf',flota(117))],'lo',transB=1)],'pr')
import zipfile
lab=zipfile.ZipFile(sys.argv[1]).read('yamnet_label_list.txt').decode().split('\n')
# familias, en el orden que espera la página
FAM=[['Singing','Choir','Yodeling','Chant','Mantra','Child singing','Rapping','Humming','Vocal music','A capella','Speech','Child speech, kid speaking','Shout','Screaming','Lullaby','Beatboxing'],
['Drum kit','Drum machine','Drum','Snare drum','Rimshot','Drum roll','Bass drum','Timpani','Tabla','Cymbal','Hi-hat','Wood block','Tambourine','Maraca','Percussion'],
['Bass guitar','Double bass'],
['Plucked string instrument','Guitar','Electric guitar','Acoustic guitar','Steel guitar, slide guitar','Tapping (guitar technique)','Strum'],
['Keyboard (musical)','Piano','Electric piano','Harpsichord'],
['Brass instrument','French horn','Trumpet','Trombone','Wind instrument, woodwind instrument','Flute','Saxophone','Clarinet','Bagpipes','Didgeridoo'],
['Bowed string instrument','String section','Violin, fiddle','Cello','Orchestra'],
['Organ','Electronic organ','Hammond organ'],['Synthesizer','Sampler'],
['Mallet percussion','Marimba, xylophone','Glockenspiel','Vibraphone','Steelpan'],['Accordion'],['Harmonica'],
['Banjo','Sitar','Mandolin','Zither','Ukulele','Harp']]
falta=[x for f in FAM for x in f if x not in lab];assert not falta,falta
z=op('Concat',[op('ReduceMax',[op('Gather',['pr',ini(f'g{i}',np.array([lab.index(x) for x in f],'i4'))],f'h{i}',axis=1)],f'j{i}',axes=[1],keepdims=1) for i,f in enumerate(FAM)],'y',axis=1)
print('activaciones',acts)
L=(F-1)*441+V;gr=H.make_graph(Ns,'inst',[H.make_tensor_value_info('x',TP.FLOAT,[L])],[H.make_tensor_value_info('y',TP.FLOAT,[P,len(FAM)])],I)
onnx.save(H.make_model(gr,opset_imports=[H.make_opsetid('',17)],ir_version=8),sys.argv[2]);print('L',L)
