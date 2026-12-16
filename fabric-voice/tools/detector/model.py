import torch, torch.nn as nn, numpy as np
from transformers import WhisperModel, WhisperFeatureExtractor

class Mel(nn.Module):
    """Whisper log-mel as matmuls (exports to plain ONNX)."""
    def __init__(self):
        super().__init__()
        fe = WhisperFeatureExtractor.from_pretrained('openai/whisper-base')
        n = 400
        win = torch.hann_window(n, periodic=True)
        k = torch.arange(201).unsqueeze(1); t = torch.arange(n).unsqueeze(0)
        ang = 2*np.pi*k*t/n
        self.register_buffer('cos', (torch.cos(ang)*win).float().unsqueeze(1))  # 201,1,400
        self.register_buffer('sin', (torch.sin(ang)*win).float().unsqueeze(1))
        self.register_buffer('fb', torch.tensor(fe.mel_filters, dtype=torch.float32).T)  # 80,201
    def forward(self, x):  # x: B,N
        x = nn.functional.pad(x.unsqueeze(1), (200, 200), mode='reflect')
        re = nn.functional.conv1d(x, self.cos, stride=160); im = nn.functional.conv1d(x, self.sin, stride=160)
        p = (re*re + im*im)[:, :, :-1]  # B,201,T
        m = torch.matmul(self.fb, p).clamp(min=1e-10).log10()
        m = torch.maximum(m, m.amax(dim=(1, 2), keepdim=True) - 8.0)
        return (m + 4.0) / 4.0

class Encoder(nn.Module):
    def __init__(self, name='openai/whisper-base', layers=None):
        super().__init__()
        e = WhisperModel.from_pretrained(name).encoder
        self.conv1, self.conv2, self.pos = e.conv1, e.conv2, e.embed_positions.weight
        self.layers = e.layers if layers is None else e.layers[:layers]
        self.ln = e.layer_norm
    def forward(self, mel):
        x = nn.functional.gelu(self.conv1(mel)); x = nn.functional.gelu(self.conv2(x))
        x = x.transpose(1, 2)
        x = x + self.pos[: x.shape[1]]
        for l in self.layers:
            y = l(x, attention_mask=None)
            x = y[0] if isinstance(y, tuple) else y
        return self.ln(x)

class Head(nn.Module):
    def __init__(self, d=512, h=128):
        super().__init__()
        self.proj = nn.Linear(d, h)
        self.c1 = nn.Conv1d(h, h, 5, padding=2); self.c2 = nn.Conv1d(h, h, 5, padding=2)
        self.out = nn.Linear(h, 1)
    def forward(self, x):  # B,T,d
        x = torch.relu(self.proj(x)).transpose(1, 2)
        x = torch.relu(self.c1(x)) + x; x = torch.relu(self.c2(x)) + x
        return self.out(x.transpose(1, 2)).squeeze(-1)  # logits B,T (50 fps)

class Detector(nn.Module):
    def __init__(self, enc, head):
        super().__init__(); self.mel, self.enc, self.head = Mel(), enc, head
    def forward(self, audio):
        return torch.sigmoid(self.head(self.enc(self.mel(audio))))
