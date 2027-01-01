# Convierte htdemucs_6s (Demucs, Meta, MIT) a pistas/demucs.onnx. Las FFT quedan fuera: las hace pistas/calidad.js.
# pip install torch onnx onnxruntime demucs
# curl -O https://dl.fbaipublicfiles.com/demucs/hybrid_transformer/5c90dfd2-34c22ccb.th
import torch,math,torch.nn.functional as F,sys
from pathlib import Path
torch.set_num_threads(4);torch.backends.mha.set_fastpath_enabled(False)
L=343980
def carga(f):
    p=torch.load(f,map_location='cpu',weights_only=False);m=p['klass'](*p['args'],**p['kwargs']);m.load_state_dict({k:v.float() for k,v in p['state'].items()});return m.eval()
class Nucleo(torch.nn.Module):
    """La red sin las FFT, que se hacen fuera"""
    def __init__(s,m):
        super().__init__();s.m=m
        m._spec=lambda x:s.esp;m._magnitude=lambda z:z
        def mk(z,x):s.sale=x;return x
        m._mask=mk;m._ispec=lambda z,n=None,scale=0:0.
    def forward(s,mix,esp):
        s.esp=esp;t=s.m(mix);return s.sale,t
class Atencion(torch.nn.Module):
    """Igual que MultiheadAttention, pero cabeza a cabeza: gasta ocho veces menos memoria"""
    def __init__(s,a):
        super().__init__();s.a=a;s.batch_first=a.batch_first
    def forward(s,q,k,v,**_):
        a=s.a;E=a.embed_dim;H=a.num_heads;d=E//H
        W,b=a.in_proj_weight,a.in_proj_bias
        Q=F.linear(q,W[:E],b[:E])[0];K=F.linear(k,W[E:2*E],b[E:2*E])[0];V=F.linear(v,W[2*E:],b[2*E:])[0]
        o=[torch.softmax(Q[:,h*d:h*d+d]*(d**-.5)@K[:,h*d:h*d+d].t(),-1)@V[:,h*d:h*d+d] for h in range(H)]
        return a.out_proj(torch.cat(o,-1))[None],None
def por_cabezas(m):
    for n,c in m.named_children():
        if isinstance(c,torch.nn.MultiheadAttention):assert c.batch_first and c._qkv_same_embed_dim;setattr(m,n,Atencion(c))
        else:por_cabezas(c)

m=carga('5c90dfd2-34c22ccb.th');x=torch.randn(1,2,L)*.1
with torch.no_grad():
    esp=m._magnitude(m._spec(x));por_cabezas(m)
    torch.onnx.export(Nucleo(m),(x,esp),'demucs32.onnx',input_names=['mix','esp'],output_names=['f','t'],opset_version=17,dynamo=False)
# pesos a media precisión; se pasan a 32 bits al cargar
import onnx,numpy as np
from onnx import numpy_helper as h,helper as H,TensorProto as T
def medio(src,dst):
    m=onnx.load(src);new=[]
    for t in list(m.graph.initializer):
        if t.data_type==T.FLOAT and np.prod(t.dims)>256:
            a=h.to_array(t).astype('f2');m.graph.initializer.remove(t);m.graph.initializer.append(h.from_array(a,t.name+'_m'));new.append(H.make_node('Cast',[t.name+'_m'],[t.name],to=T.FLOAT))
    for n in list(m.graph.node):
        if n.op_type=='Constant' and n.attribute[0].t.data_type==T.FLOAT and len(n.attribute[0].t.raw_data)>2048:
            a=h.to_array(n.attribute[0].t);
            if a.size>5000:
                m.graph.initializer.append(h.from_array(a.astype('f2'),n.output[0]+'_m'));new.append(H.make_node('Cast',[n.output[0]+'_m'],[n.output[0]],to=T.FLOAT));m.graph.node.remove(n)
    old=list(m.graph.node);del m.graph.node[:];m.graph.node.extend(new+old);onnx.save(m,dst)
medio('demucs32.onnx','../pistas/demucs.onnx')
