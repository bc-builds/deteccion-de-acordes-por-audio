# Convierte 17_HP-Wind_Inst-UVR (Ultimate Vocal Remover, de Anjok07 y aufr33) a pistas/vientos.onnx, con las convoluciones en 8 bits.
# pip install torch numpy onnx onnxruntime soundfile; pip download --no-deps audio-separator && unzip audio_separator*.whl -d aud
# El modelo: https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/17_HP-Wind_Inst-UVR.pth
# Uso: python convertir_vientos.py 17_HP-Wind_Inst-UVR.pth música1.wav música2.wav … (estéreo a 44,1 kHz, con vientos: sirven para ajustar los 8 bits)
# Los espectros de cada banda se calculan a 44,1 kHz con ventanas equivalentes, así no hay que remuestrear.
import sys,json,math,torch,numpy as np,types,importlib.util,torch.nn.functional as F
B='aud/audio_separator/separator/uvr_lib_v5/vr_network/'
pk=types.ModuleType('uvrnet');pk.__path__=[B];sys.modules['uvrnet']=pk
import importlib;nets=importlib.import_module('uvrnet.nets');nn2=importlib.import_module('uvrnet.nets_new')
class VR(torch.nn.Module):
    def __init__(s,pth,params,arq,T=512,ventana=3840,inv=False):
        super().__init__();mp=json.load(open(B+'modelparams/'+params+'.json'));s.mp=mp;s.inv=inv
        s.red=nn2.CascadedNet(mp['bins']*2,arq,nout=64,nout_lstm=128) if arq==218409 else nets.determine_model_capacity(mp['bins']*2,arq);s.red.load_state_dict(torch.load(pth,map_location='cpu',weights_only=True));s.red.eval()
        s.hop=mp['band'][max(mp['band'])]['hl'];s.T=T;s.ms=mp.get('mid_side_b2',False);s.sb=mp['band']['1']['crop_stop']
        s.M=M=max(int(44100/b['sr']*b['n_fft']) for b in mp['band'].values());s.fre=[]
        s.L=(T-1)*s.hop;s.K=[]
        for i,b in mp['band'].items():
            r=44100//b['sr'];n=b['n_fft']*r;k=np.arange(b['crop_start'],b['crop_stop']);t=np.arange(n)
            w=(.5-.5*np.cos(2*np.pi*t/n))/r;a=2*np.pi*np.outer(t,k)/n
            D=np.zeros((M,2*len(k)),'f4');o=(M-n)//2;D[o:o+n]=np.concatenate([np.cos(a)*w[:,None],-np.sin(a)*w[:,None]],1)
            s.register_buffer('D'+i,torch.from_numpy(D));s.K.append((i,len(k)));s.fre+=list(k*44100/n)
        pre=torch.ones(mp['bins']+1);g0=1
        if arq==218409:pre[mp['pre_filter_start']-1:mp['pre_filter_stop']]=torch.linspace(1,0,mp['pre_filter_stop']-mp['pre_filter_start']+1);pre[mp['pre_filter_stop']:]=0
        else:
         for b in range(mp['pre_filter_start']+1,mp['pre_filter_stop']):g=10**(-(b-mp['pre_filter_start'])*(3.5-g0)/20);g0=g;pre[b]*=g
        s.register_buffer('pre',pre)
        # de las bandas a un espectro único de ventana N: interpola la máscara con cruces suaves entre bandas
        N=s.N=2048;f=np.arange(N//2+1)*44100/N;W=np.zeros((N//2+1,mp['bins']+1),'f4');o=0;Bs=[]
        for (i,c) in s.K:fr=np.array(s.fre[o:o+c]);Bs.append((o,c,fr));o+=c
        for j,x in enumerate(f):
            # se prefiere la banda más baja que llega hasta ahí con margen
            q=[q for q,(o,c,fr) in enumerate(Bs) if x<=fr[-1]*.92] or [len(Bs)-1];o,c,fr=Bs[q[0]]
            p=np.interp(x,fr,np.arange(c));a=int(p);W[j,o+a]+=1-(p-a)
            if p>a:W[j,o+a+1]+=p-a
        s.register_buffer('W',torch.from_numpy(W))
        t=np.arange(N);w=np.sqrt(.5-.5*np.cos(2*np.pi*t/N));a=2*np.pi*np.outer(t,np.arange(N//2+1))/N
        s.register_buffer('A',torch.from_numpy(np.concatenate([np.cos(a)*w[:,None],-np.sin(a)*w[:,None]],1).astype('f4')))
        e=np.full(N//2+1,2.);e[0]=e[-1]=1
        s.register_buffer('e',torch.from_numpy((np.concatenate([e,e])/N).astype('f4')))
        nor=np.zeros(s.L+N);
        for q in range(T):nor[q*s.hop:q*s.hop+N]+=w*w
        s.register_buffer('nor',torch.from_numpy((1/np.maximum(nor,1e-3)).astype('f4'))[N//2:N//2+s.L])
    def espectro(s,x,D): # [2,L] -> [2,T,2k]; cada columna de D es un filtro
        n=D.shape[0];return F.conv1d(F.pad(x[:,None],(n//2,n//2)),D.T[:,None],stride=s.hop)[...,:s.T].transpose(1,2)
    def mascara(s,x,pico):
        y=torch.stack([x[1]+x[0]*.5,x[0]-x[1]*.5]) if s.ms else x
        ms=[]
        for i,c in s.K:
            z=s.espectro(y,getattr(s,'D'+i));ms.append(torch.sqrt(z[...,:c]**2+z[...,c:]**2+1e-12))
        m=torch.cat(ms+[torch.zeros(2,s.T,1)],-1)*s.pre
        return s.red((m/pico).transpose(1,2)[None])[0].transpose(1,2)
    def forward(s,x,pico):
        m=s.mascara(x,pico)
        if s.inv:m=1-m
        y=torch.stack([x[1]+x[0]*.5,x[0]-x[1]*.5]) if s.ms else x
        z=s.espectro(y,s.A);m=m@s.W.T;z=z*torch.cat([m,m],-1)
        o=F.conv_transpose1d(z.transpose(1,2),(s.A.T*s.e[:,None])[:,None],stride=s.hop)[:,0,s.N//2:s.N//2+s.L]*s.nor
        return torch.stack([o[1]/1.25+.4*o[0],o[0]/1.25-.4*o[1]]) if s.ms else o

import onnx,onnxruntime as ort,soundfile as sf
from onnx import numpy_helper as h,helper as H,TensorProto as TP
from onnxruntime.quantization import quantize_static,QuantType,QuantFormat,CalibrationDataReader,CalibrationMethod
torch.set_grad_enabled(False);v=VR(sys.argv[1],'4band_v3',218409,inv=True) # el modelo da «sin vientos»: se queda con lo contrario
torch.onnx.export(v,(torch.randn(2,v.L)*.1,torch.tensor(40.)),'v32.onnx',input_names=['x','pico'],output_names=['y'],opset_version=17,dynamo=False,do_constant_folding=False)
o=ort.SessionOptions();o.graph_optimization_level=ort.GraphOptimizationLevel.ORT_ENABLE_BASIC;o.optimized_model_filepath='vb.onnx';ort.InferenceSession('v32.onnx',o,providers=['CPUExecutionProvider'])
class Musica(CalibrationDataReader):
    def __init__(s):s.i=iter([{'x':np.pad(x[:,:v.L],((0,0),(0,max(0,v.L-x.shape[1])))),'pico':np.array(40,'f4')} for x in (sf.read(f,dtype='float32',always_2d=True)[0].T for f in sys.argv[2:])])
    def get_next(s):return next(s.i,None)
cs=[n.name for n in onnx.load('vb.onnx').graph.node if n.op_type=='Conv'] # la primera y la última se quedan en 32 bits
quantize_static('vb.onnx','v8.onnx',Musica(),quant_format=QuantFormat.QDQ,op_types_to_quantize=['Conv'],nodes_to_exclude=[cs[0],cs[-1]],per_channel=True,activation_type=QuantType.QUInt8,weight_type=QuantType.QInt8,calibrate_method=CalibrationMethod.MinMax)
m=onnx.load('v8.onnx');g=m.graph;new=[] # lo demás se guarda en 16
for t in list(g.initializer):
    a=h.to_array(t)
    if t.data_type==TP.FLOAT and a.size>2000:g.initializer.append(h.from_array(a.astype('f2'),t.name+'m'));new.append(H.make_node('Cast',[t.name+'m'],[t.name],to=TP.FLOAT));g.initializer.remove(t)
old=list(g.node);del g.node[:];g.node.extend(new+old);del g.value_info[:];onnx.save(m,'../pistas/vientos.onnx')
