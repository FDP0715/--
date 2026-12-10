"""Pinned public voices for the original app's TTS language list."""

from tts_extra_a import TTS_PACKS as EXTRA_A
from tts_extra_b import TTS_PACKS as EXTRA_B


def voice(code, repo, revision, weights, sha256, *sidecars):
    files = (weights, *sidecars)
    return {
        "repo": f"csukuangfj/{repo}",
        "rev": revision,
        "directory": f"tts-language-packs/{code}",
        "required": files,
        "include": files,
        "weights_sha": sha256,
    }


def piper(code, name, revision, sha256):
    return voice(code, f"vits-piper-{name}", revision, f"{name}.onnx", sha256,
                 "tokens.txt", f"{name}.onnx.json", "MODEL_CARD")


TTS_PACKS = {
    "tts-ar": piper("ar", "ar_JO-kareem-medium", "d05103ccf42f2b625d36c406da2646edd95ea353",
                    "f942091e1fdb7221b289256cc2238295b5472d326029532f79bb84836380fe53"),
    "tts-de": piper("de", "de_DE-thorsten-medium", "da8bed7888b27d17e1aa8fbd53e6703ab939583a",
                    "1c305abe13dda2f50a9783da3e7645396833cdf2d09f24fa9a823c91293d65a6"),
    "tts-es": piper("es", "es_ES-davefx-medium", "d5cddb304d484989611c1684db8878d4ef2fc506",
                    "329fc723ef304f8688df9ef819eea169a4181f60a77f53e087b19dbca07b09f8"),
    "tts-fr": piper("fr", "fr_FR-siwis-medium", "6b956227093bc8f9c05e5549508c4a510e97ef26",
                    "830f55d861ce7c8a442fd5593890ff5ee50c9d5efd4c4f42d24d537fe46d2d52"),
    "tts-id": piper("id", "id_ID-news_tts-medium", "92e236bcdec557d138aaa96bea6944dfa856f4d4",
                    "3c2e55d7b8485b9c132383f07e6fc6807b54ed8d6f4a8f54d1d4d4740d2b54ff"),
    "tts-it": piper("it", "it_IT-riccardo-x_low", "e951548ed9492b44509cdc22e31db407b3ee76b4",
                    "9257d8a673115e996f29b6183a8f672008f2b8c537894a675addf347aa7e45b6"),
    "tts-ja": {
        "repo": "threebobss/supertonic-3-tts-int8-sherpa",
        "rev": "a37d311c1c7c0b222b587636324847f19ade05c2",
        "directory": "tts-language-packs/ja-supertonic",
        "required": ("vector_estimator.int8.onnx", "duration_predictor.int8.onnx", "text_encoder.int8.onnx",
                     "vocoder.int8.onnx", "tts.json", "unicode_indexer.bin", "voice.bin", "LICENSE", "README.md"),
        "weights_sha": "20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd",
        "frontend": "supertonic",
    },
    "tts-ko": voice("ko", "vits-mimic3-ko_KO-kss_low", "051cb2dc6afc643eee4b980d9d2cac9d6b15541c",
                    "ko_KO-kss_low.onnx", "552af73776a1c2a705d828e1435592419eb42b1de9cc2bcb3bb5bcf6efb90cd9",
                    "tokens.txt", "ko_KO-kss_low.onnx.json", "README.md"),
    "tts-ms": {
        "repo": "willwade/mms-tts-multilingual-models-onnx",
        "rev": "4f49fc254f11ddb0e35fbf25b6e48b04463a6779",
        "directory": "tts-language-packs/ms",
        "required": ("zlm/model.onnx", "zlm/tokens.txt", "zlm/sample.wav", "README.md"),
        "include": ("zlm/model.onnx", "zlm/tokens.txt", "zlm/sample.wav", "README.md"),
        "weights_sha": "4bcb70903e8ec84a94cd0e64c35633f365d4f44bd016d399b1bb8e7b4eb5894b",
    },
    "tts-ms-yati": {
        "repo": "Suarify/kecil-tts-yati-v0.5.0",
        "rev": "7830b03a91dc82509985c48fbeb0524c11e4de21",
        "directory": "tts-language-packs/ms-yati",
        "required": ("onnx/model_quantized.onnx", "config.json", "tokenizer.json", "LICENSE", "NOTICE",
                     "README.md", "dist/suaradee-0.5.0-py3-none-any.whl"),
        "weights_sha": "7725a91cc5ee2c47dfa874ac8a06ad8e9c889f902579b3620a5e4f41310d2482",
    },
    "tts-pt": piper("pt", "pt_BR-faber-medium", "4f385076a8f9d5bc7b4cd9fea4dc77e6e8ca8167",
                    "39fb6b580d6d40a3230b7a9d0851d282074537b9694892b5b3cd90ff87c6cbb3"),
    "tts-ru": piper("ru", "ru_RU-irina-medium", "b095bed45c39813266edf14ffa2bade5ebfc929c",
                    "c88536aaa9d823b20d1225e19759553bff546bc09cbf186d9d40919665be03bc"),
    "tts-th": voice("th", "vits-mms-tha", "816cee81ebb6b4f94712a18331e62d9f4ca50609", "model.onnx",
                    "a59db5812d58bf45cf3352d5ce42426eb07c897a56901f45901cc3df87e8b170",
                    "tokens.txt", "config.json", "README.md"),
    "tts-yue": voice("yue", "vits-cantonese-hf-xiaomaiiwn", "27e0da148bbe6c120107c0d6d01c218337f803e8",
                     "vits-cantonese-hf-xiaomaiiwn.onnx",
                     "7d8d4f5550b607999417a99131b034c8cc2b8dca69f9e9fdefeff6655643c139",
                     "tokens.txt", "lexicon.txt", "rule.fst", "config.json"),
    **EXTRA_A,
    **EXTRA_B,
}
