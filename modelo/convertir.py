"""Convierte Spleeter 4stems (Deezer, licencia MIT) a cuatro ONNX con pesos de 8 bits.

  curl -L https://github.com/deezer/spleeter/releases/download/v1.4.0/4stems.tar.gz | tar xz -C m
  pip install tensorflow-cpu onnx "numpy<2.4"
  python convertir.py m salida
"""
import sys, numpy as np, onnx, tensorflow as tf
from onnx import helper as H, numpy_helper as N, TensorProto as T

LIMITE = 1_000_000
ck = tf.train.load_checkpoint(sys.argv[1] + '/model')
get = lambda n, i, w: ck.get_tensor(n + ('_%d' % i if i else '') + '/' + w)

def pista(k):
    nodes, ini = [], []
    def const(name, a): ini.append(N.from_array(np.ascontiguousarray(a), name)); return name
    def pesos(name, w, eje):  # las capas grandes, en int8 por canal; las pequeñas son más sensibles
        if w.size < LIMITE: return const(name, w)
        red = tuple(i for i in range(4) if i != eje)
        s = np.maximum(np.abs(w).max(axis=red), 1e-8).astype(np.float32) / 127
        q = np.clip(np.round(w / s.reshape([-1 if i == eje else 1 for i in range(4)])), -127, 127).astype(np.int8)
        nodes.append(H.make_node('DequantizeLinear', [const(name + '_q', q), const(name + '_s', s), const(name + '_z', np.zeros(len(s), np.int8))], [name], axis=eje))
        return name
    def op(t, xs, out, **a): nodes.append(H.make_node(t, xs, [out], **a)); return out
    def bn(x, i): return op('BatchNormalization', [x] + [const(f'bn{i}{w}', get('batch_normalization', 12*k+i, w)) for w in ('gamma', 'beta', 'moving_mean', 'moving_variance')], f'bn{i}', epsilon=1e-3)
    x, saltos = 'x', []
    for i in range(6):
        c = op('Conv', [x, pesos(f'cw{i}', get('conv2d', 7*k+i, 'kernel').transpose(3, 2, 0, 1), 0), const(f'cb{i}', get('conv2d', 7*k+i, 'bias'))], f'c{i}', strides=[2, 2], pads=[1, 1, 2, 2])
        saltos.append(c)
        if i < 5: x = op('Elu', [bn(c, i)], f'ce{i}')
    x = saltos[5]
    for i in range(6):
        u = op('ConvTranspose', [x, pesos(f'uw{i}', get('conv2d_transpose', 6*k+i, 'kernel').transpose(3, 2, 0, 1), 1), const(f'ub{i}', get('conv2d_transpose', 6*k+i, 'bias'))], f'u{i}', strides=[2, 2], pads=[1, 1, 2, 2])
        x = bn(op('Elu', [u], f'ue{i}'), 6 + i)
        if i < 5: x = op('Concat', [saltos[4 - i], x], f'cat{i}', axis=1)
    x = op('Conv', [x, pesos('fw', get('conv2d', 7*k+6, 'kernel').transpose(3, 2, 0, 1), 0), const('fb', get('conv2d', 7*k+6, 'bias'))], 'f', dilations=[2, 2], pads=[3, 3, 3, 3])
    op('Sigmoid', [x], 'mascara')
    forma = [1, 2, 512, 1024]  # canal, tiempo, frecuencia
    g = H.make_graph(nodes, 'spleeter', [H.make_tensor_value_info('x', T.FLOAT, forma)], [H.make_tensor_value_info('mascara', T.FLOAT, forma)], ini)
    m = H.make_model(g, opset_imports=[H.make_opsetid('', 13)], ir_version=8)
    onnx.checker.check_model(m)
    return m

if __name__ == '__main__':
    for k, n in enumerate(['voz', 'bateria', 'bajo', 'resto']):
        onnx.save(pista(k), f'{sys.argv[2]}/{n}.onnx')
