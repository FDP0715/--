"""Pinned public Sherpa VITS packs for eleven supplemental TTS languages."""


def _pack(code, repo, revision, sha256, *files):
    return {
        "repo": repo,
        "rev": revision,
        "directory": f"tts-language-packs/{code}",
        "required": files,
        "include": files,
        "weights_sha": sha256,
    }


def _piper(code, name, revision, sha256, owner="csukuangfj"):
    model = f"{name}.onnx"
    return _pack(code, f"{owner}/vits-piper-{name}", revision, sha256,
                 model, "tokens.txt", f"{model}.json", "MODEL_CARD")


TTS_PACKS = {
    "tts-tr": _piper("tr", "tr_TR-fahrettin-medium", "ec73b891c2f4f9b14b1f14dab62b90ea0eb983ad",
                     "5809ca3765979ec7bb419ef67a86e0348bcf605cc70a9818417c62d473059c0c"),
    "tts-vi": _piper("vi", "vi_VN-vais1000-medium", "3d92898cf942406c23330da466a831d3d923c2a2",
                     "7264e130a2f2e62c2dd586e3790ba054b669f9f72a2bdb2c0d60207136611576"),
    "tts-hi": _piper("hi", "hi_IN-priyamvada-medium", "ec05e05b3eae80817ea62258d13f4d42e46cd1c2",
                     "8871f3e07adb6ca490f8dbcd3956a8647c53c35b5d0a1c2a8d097b3bf721a31b"),
    "tts-pl": _piper("pl", "pl_PL-gosia-medium", "bdee685fb766e9f9c97caa75094f9a3d13441521",
                     "6e02e04a26ff2a96fe5780dad58df0d5249177ba96a6bbe1fe2ba5a6714d17e4"),
    "tts-cs": _piper("cs", "cs_CZ-jirka-medium", "14061e2f0c1b212be50bc32445e77b490c041ef4",
                     "d41a2b0a0d488c5796b8eed3403155ee0556b7642268111f655334df97e918b8"),
    "tts-nl": _piper("nl", "nl_NL-mls-medium", "12a0255aae38537f7511b7139e3445b84866e771",
                     "9e3d6e14dd200cc1f077d8d92d9bc5ec9a489bb55c8feedaca41c5529f335f94"),
    "tts-fa": _piper("fa", "fa_IR-amir-medium", "e852208889c7cb924b8b43eace4e8bff847b13a1",
                     "5a832803df099857d92cf7ec1e340c7ef6910433f089d9aca9ff1ebf9b7fa6c5"),
    "tts-ur": _piper("ur", "ur_PK-fasih-medium", "f9ccfa0b17b80e5558d2f223971f87e13ba7fb9c",
                     "07c397de680fcd8140269ce8519cc62c158b2f44979a9415065bb261b6fdff35",
                     owner="csukuangfj2"),
    "tts-he": _pack("he", "willwade/mms-tts-multilingual-models-onnx",
                    "4f49fc254f11ddb0e35fbf25b6e48b04463a6779",
                    "0ca8214041a8af3fa7765054ca73a825509a8e640e8fda0d72d4347563e3b178",
                    "heb/model.onnx", "heb/tokens.txt", "README.md"),
    "tts-uk": _piper("uk", "uk_UA-lada-x_low", "3974c8da833c1c9ca9a6e955fe238e350d4870eb",
                     "23412cc9d3d025a06080b25c1cc3362bf7c216d3466e40c6fbf6547cde3a9943"),
    "tts-kk": _piper("kk", "kk_KZ-issai-high", "22e6357072c742143b1fa7704391386a3756e8a4",
                     "2a2e21c96f21dae5e160c55f0ab969e9fb71f355b33d81ffd2d6c3927b1c9aef"),
}
