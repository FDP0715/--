#!/usr/bin/env python3
"""Exercise the pinned public Marian graphs on CPU; not the Android backend."""
import json
from pathlib import Path

import numpy as np
import onnxruntime as ort
import sentencepiece as spm


def translate(folder, text):
    vocab = json.loads((folder / "vocab.json").read_text(encoding="utf-8"))
    pieces = {index: piece for piece, index in vocab.items()}
    config = json.loads((folder / "generation_config.json").read_text(encoding="utf-8"))
    source = spm.SentencePieceProcessor(model_file=str(folder / "source.spm"))
    target = spm.SentencePieceProcessor(model_file=str(folder / "target.spm"))
    opt = ort.SessionOptions()
    opt.intra_op_num_threads = 2
    encoder, decoder = [
        ort.InferenceSession(str(folder / "onnx" / name), opt, providers=["CPUExecutionProvider"])
        for name in ("encoder_model_quantized.onnx", "decoder_model_merged_quantized.onnx")
    ]
    eos, start = config["eos_token_id"], config["decoder_start_token_id"]
    ids = np.array([[*(vocab.get(piece, vocab["<unk>"]) for piece in source.encode(text, out_type=str)),
                     eos]], dtype=np.int64)
    mask = np.ones_like(ids)
    hidden, = encoder.run(None, {"input_ids": ids, "attention_mask": mask})
    cache = {item.name: np.zeros((1, int(item.shape[1]), 0, int(item.shape[3])), dtype=np.float32)
             for item in decoder.get_inputs() if item.name.startswith("past_key_values.")}
    outputs = [item.name for item in decoder.get_outputs()]
    token = start
    generated = []
    for step in range(128):
        prediction = decoder.run(None, {
            "input_ids": np.array([[token]], dtype=np.int64),
            "encoder_attention_mask": mask,
            "encoder_hidden_states": hidden,
            "use_cache_branch": np.array([step != 0], dtype=np.bool_),
            **cache,
        })
        logits = prediction[0][0, -1]
        logits[config["pad_token_id"]] = -np.inf
        token = int(logits.argmax())
        if token == eos:
            return target.decode([pieces[index] for index in generated])
        generated.append(token)
        for name, value in zip(outputs[1:], prediction[1:]):
            if step == 0 or ".decoder." in name:
                cache[name.replace("present.", "past_key_values.", 1)] = value
    raise ValueError(f"{folder.name}: no EOS within the smoke test token limit")


if __name__ == "__main__":
    root = Path(__file__).resolve().parents[1] / "models/reference/marian-onnx"
    for pair, text, expected in (
        ("en-zh", "The train leaves at eight.", ("火车", "列车")),
        ("zh-en", "你好，欢迎来到北京。", ("beijing",)),
    ):
        result = translate(root / pair, text)
        if not any(term in result.lower() for term in expected):
            raise AssertionError(f"{pair}: unexpected result: {result}")
        print(f"{pair}: {result}", flush=True)
