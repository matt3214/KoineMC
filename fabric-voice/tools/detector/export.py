import sys, torch, numpy as np, onnxruntime as ort, time
sys.path.insert(0, '/tmp/det')
from model import Encoder, Head, Detector
ck = torch.load(sys.argv[1]); enc, head = Encoder().eval(), Head().eval()
head.load_state_dict(ck['head'])
if ck.get('enc'): enc.load_state_dict(ck['enc'])
det = Detector(enc, head).eval(); out = sys.argv[2]
x = torch.randn(1, 16000 * 4) * 0.1
torch.onnx.export(det, (x,), out + '.f32.onnx', input_names=['audio'], output_names=['english'],
                  dynamic_axes={'audio': {1: 'n'}, 'english': {1: 't'}}, opset_version=17, dynamo=False)
from onnxruntime.quantization import quantize_dynamic, QuantType
quantize_dynamic(out + '.f32.onnx', out, weight_type=QuantType.QInt8)
for f in (out + '.f32.onnx', out):
    s = ort.InferenceSession(f, providers=['CPUExecutionProvider'])
    for n in (16000 * 2, 16000 * 8):
        a = (np.random.randn(1, n) * 0.1).astype('float32'); s.run(None, {'audio': a}); t = time.time(); r = s.run(None, {'audio': a})[0]
        with torch.no_grad(): ref = det(torch.tensor(a)).numpy()
        print(f, n // 16000, 's', r.shape, round(time.time() - t, 3), 'max diff', float(np.abs(r - ref).max()))
