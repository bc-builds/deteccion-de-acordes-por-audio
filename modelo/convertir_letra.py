"""Prepara Whisper small (OpenAI, licencia MIT) para Mozart.
Parte de los .onnx de sherpa-onnx y los rehace: el espectro va dentro, la caché crece con el texto y, además de la
palabra siguiente, dice a qué momento del audio atiende (para saber cuándo se canta cada palabra). Todo en 8 bits.
Uso: python convertir_letra.py carpeta-de-sherpa salida"""
import sys, os, base64, json, hashlib, numpy as np, onnx, torch, torch.nn.functional as F
from onnx import numpy_helper as h, helper as H, TensorProto as T
from onnxruntime.quantization import quantize_dynamic, QuantType
ent, sal = sys.argv[1:3]; os.makedirs(sal, exist_ok=True)
D, K, N = 768, 12, 12
CABEZAS = [(5, 3), (5, 9), (8, 0), (8, 4), (8, 7), (8, 8), (9, 0), (9, 7), (9, 9), (10, 5)]  # las que siguen el audio, según OpenAI

def lee(f):
    g = onnx.load(f).graph; I = {t.name: torch.tensor(h.to_array(t).copy()) for t in g.initializer}
    # los pesos no traen nombre, pero salen en el orden en que se usan
    return I, *[[I[i] for n in g.node if n.op_type == o for i in n.input if i in I and not any(x in i for x in ('_ln', 'ln_post', '.ln.', 'positional', 'embedding'))] for o in ('MatMul', 'Add', 'Conv')]
def mels():
    f = np.linspace(0, 8000, 201); hz = lambda m: np.where(m < 15, m * 200 / 3, 1000 * np.exp((m - 15) * np.log(6.4) / 27)); tope = 15 + np.log(8) * 27 / np.log(6.4)
    p = hz(np.linspace(0, tope, 82)); W = np.maximum(0, np.minimum((f - p[:-2, None]) / (p[1:-1] - p[:-2])[:, None], (p[2:, None] - f) / (p[2:] - p[1:-1])[:, None]))
    return torch.tensor((W * (2 / (p[2:] - p[:-2]))[:, None]).astype('f4'))
P = lambda t: torch.nn.Parameter(t, requires_grad=False)
class Lin(torch.nn.Module):
    def __init__(s, w, b=None): super().__init__(); s.w = P(w); s.b = None if b is None else P(b)
    def forward(s, x): x = x @ s.w; return x if s.b is None else x + s.b
class Norma(torch.nn.Module):
    def __init__(s, w, b): super().__init__(); s.w = P(w); s.b = P(b)
    def forward(s, x): return F.layer_norm(x, (D,), s.w, s.b, 1e-5)
parte = lambda x: x.reshape(-1, K, D // K).transpose(0, 1)
def atiende(q, k, v, mask=None):
    a = parte(q) * (D // K) ** -.5 @ parte(k).transpose(1, 2)
    if mask is not None: a = a + mask
    a = torch.softmax(a, -1); return (a @ parte(v)).transpose(0, 1).reshape(-1, D), a

class Oido(torch.nn.Module):
    """Audio de 30 s a 16 kHz -> lo que necesita el que escribe"""
    def __init__(s, I, M, S, C):
        super().__init__(); A = 'audioEncoder.'; t = torch.arange(400) * 2 * np.pi / 400; w = torch.hann_window(400)
        s.dft = P(torch.cat([torch.cos(t * k)[None] * w for k in range(201)] + [torch.sin(t * k)[None] * w for k in range(201)])[:, None]); s.mel = P(mels())
        s.c1, s.b1, s.c2, s.b2 = map(P, C); s.pos = P(I[A + 'positional_embedding']); i, j = iter(M), iter(S); s.L = torch.nn.ModuleList()
        for n in range(N):
            p = f'{A}blocks.{n}.'; B = lambda x: I[p + x + '.bias']
            s.L.append(torch.nn.ModuleDict({'n1': Norma(I[p + 'attn_ln.weight'], B('attn_ln')), 'q': Lin(next(i), next(j)), 'k': Lin(next(i)), 'v': Lin(next(i), next(j)), 'o': Lin(next(i), next(j)), 'n2': Norma(I[p + 'mlp_ln.weight'], B('mlp_ln')), 'm0': Lin(next(i), next(j)), 'm2': Lin(next(i), next(j))}))
        s.ln = Norma(I[A + 'ln_post.weight'], I[A + 'ln_post.bias']); s.ck = torch.nn.ModuleList(); s.cv = torch.nn.ModuleList()
        for n in range(N): s.ck.append(Lin(next(i))); s.cv.append(Lin(next(i), next(j)))
        assert next(i, None) is None and next(j, None) is None
    def forward(s, audio):
        x = F.pad(audio[None, None], (200, 200), mode='reflect'); x = F.conv1d(x, s.dft, stride=160)[:, :, :3000]; x = x[:, :201] ** 2 + x[:, 201:] ** 2
        x = torch.log10(torch.clamp(s.mel @ x, min=1e-10)); x = (torch.maximum(x, x.max() - 8) + 4) / 4
        x = F.gelu(F.conv1d(x, s.c1, s.b1, padding=1)); x = F.gelu(F.conv1d(x, s.c2, s.b2, stride=2, padding=1)); x = x[0].T + s.pos.reshape(1500, D)
        for l in s.L:
            y = l['n1'](x); x = x + l['o'](atiende(l['q'](y), l['k'](y), l['v'](y))[0]); x = x + l['m2'](F.gelu(l['m0'](l['n2'](x))))
        x = s.ln(x); return torch.stack([c(x) for c in s.ck]), torch.stack([c(x) for c in s.cv])

class Escribe(torch.nn.Module):
    def __init__(s, I, M, S):
        super().__init__(); A = 'textDecoder.'; s.E = P(I[A + 'token_embedding.weight'].T.contiguous()); s.pos = P(I[A + 'positional_embedding'].reshape(-1, D)); i, j = iter(M), iter(S); s.L = torch.nn.ModuleList()
        for n in range(N):
            p = f'{A}blocks.{n}.'; B = lambda x: I[p + x + '.bias']; ln = lambda x: Norma(I[p + x + '.weight'], B(x))
            s.L.append(torch.nn.ModuleDict({'n1': ln('attn_ln'), 'q': Lin(next(i), next(j)), 'k': Lin(next(i)), 'v': Lin(next(i), next(j)), 'o': Lin(next(i), next(j)), 'n2': ln('cross_attn_ln'), 'cq': Lin(next(i), next(j)), 'co': Lin(next(i), next(j)), 'n3': ln('mlp_ln'), 'm0': Lin(next(i), next(j)), 'm2': Lin(next(i), next(j))}))
        assert next(i, None) is None and next(j, None) is None; s.ln = Norma(I[A + 'ln.weight'], I[A + 'ln.bias'])
    def forward(s, tokens, k, v, ak, av):
        p = k.shape[1]; n = tokens.shape[0]; x = s.E[:, tokens].T + s.pos[p:p + n]; nk, nv, mira = [], [], []
        mask = torch.triu(torch.full((n, p + n), -1e9), diagonal=1 + p)
        for j, l in enumerate(s.L):
            y = l['n1'](x); a, b = torch.cat([k[j], l['k'](y)]), torch.cat([v[j], l['v'](y)]); nk.append(a); nv.append(b); x = x + l['o'](atiende(l['q'](y), a, b, mask)[0])
            y, w = atiende(l['cq'](l['n2'](x)), ak[j], av[j]); x = x + l['co'](y); mira += [w[c] for m, c in CABEZAS if m == j]; x = x + l['m2'](F.gelu(l['m0'](l['n3'](x))))
        return s.ln(x[-1:]) @ s.E, torch.stack(nk), torch.stack(nv), torch.stack(mira).mean(0)[-1]

oido, escribe = Oido(*lee(f'{ent}/small-encoder.onnx')).eval(), Escribe(*lee(f'{ent}/small-decoder.onnx')[:3]).eval(); au = torch.zeros(480000); k0 = torch.zeros(N, 3, D)
with torch.no_grad():
    ak, av = oido(au); kw = dict(opset_version=17, dynamo=False, do_constant_folding=True)
    torch.onnx.export(oido, (au,), f'{sal}/o.onnx', input_names=['audio'], output_names=['ak', 'av'], **kw)
    torch.onnx.export(escribe, (torch.tensor([50258, 50262]), k0, k0, ak, av), f'{sal}/e.onnx', input_names=['tokens', 'k', 'v', 'ak', 'av'], output_names=['sigue', 'nk', 'nv', 'mira'], dynamic_axes={'tokens': {0: 'n'}, 'k': {1: 'p'}, 'v': {1: 'p'}, 'nk': {1: 'q'}, 'nv': {1: 'q'}}, **kw)
for a, b in (('o', 'letra-oido'), ('e', 'letra-escribe')):
    quantize_dynamic(f'{sal}/{a}.onnx', f'{sal}/{b}.onnx', op_types_to_quantize=['MatMul'], per_channel=True, weight_type=QuantType.QInt8)
# La tabla de palabras sirve para leer y para escribir: se guarda una sola vez, en 8 bits
m = onnx.load(f'{sal}/letra-escribe.onnx'); g = m.graph; I = {t.name: t for t in g.initializer}
E = next(n for n, t in I.items() if t.data_type == T.FLOAT and sorted(t.dims) == [D, 51865]); n = next(n for n in g.node if n.op_type == 'Gather' and n.input[0] == E); q = next(x for x in I if x.startswith(E) and x.endswith('_quantized')); esc = next(x for x in I if x.startswith(E) and x.endswith('_scale'))
i = list(g.node).index(n); tk, out = n.input[1], n.output[0]; g.node.remove(n)
for j, x in enumerate([H.make_node('Gather', [q, tk], ['emb8'], axis=1), H.make_node('Cast', ['emb8'], ['embf'], to=T.FLOAT), H.make_node('Gather', [esc, tk], ['embs'], axis=0), H.make_node('Mul', ['embf', 'embs'], [out])]): g.node.insert(i + j, x)
g.initializer.remove(I[E]); onnx.save(m, f'{sal}/letra-escribe.onnx')
# El vocabulario, en una línea por palabra (base64 porque hay letras partidas en dos)
with open(f'{ent}/small-tokens.txt') as f: v = [l.split()[0] if len(l.split()) > 1 and l[0] != '=' else '' for l in f]
open(f'{sal}/letra-palabras.txt', 'w').write('\n'.join(v[:50257]))
for a in ('o', 'e'): os.remove(f'{sal}/{a}.onnx')
for f in sorted(os.listdir(sal)): print(f, os.path.getsize(f'{sal}/{f}'), hashlib.sha256(open(f'{sal}/{f}', 'rb').read()).hexdigest())
