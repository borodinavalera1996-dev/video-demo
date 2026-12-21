import json, sys
from faster_whisper import WhisperModel
engine = WhisperModel(sys.argv[2] if len(sys.argv) > 2 else "small", device="cpu", compute_type="int8")
chunks, meta = engine.transcribe(sys.argv[1], beam_size=5, vad_filter=True)
rows = [{"start": round(c.start, 2), "end": round(c.end, 2), "text": c.text.strip()} for c in chunks]
print(json.dumps({"lang": meta.language, "rows": rows}, ensure_ascii=False))
