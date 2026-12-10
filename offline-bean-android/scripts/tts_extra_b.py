"""Pinned public Sherpa VITS reference voices for 11 more Demo languages."""

MMS_REPO = "willwade/mms-tts-multilingual-models-onnx"
MMS_REV = "4f49fc254f11ddb0e35fbf25b6e48b04463a6779"


def voice(code, repo, revision, weights, sha256, *sidecars):
    files = (weights, *sidecars)
    return {
        "repo": repo,
        "rev": revision,
        "directory": f"tts-language-packs/{code}",
        "required": files,
        "include": files,
        "weights_sha": sha256,
    }


def mms(code, iso, sha256, *, has_sample=True):
    sidecars = (f"{iso}/sample.wav",) if has_sample else ()
    return voice(code, MMS_REPO, MMS_REV, f"{iso}/model.onnx", sha256,
                 f"{iso}/tokens.txt", *sidecars, "README.md")


def mimic3(code, model, revision, sha256):
    return voice(code, f"csukuangfj/vits-mimic3-{model}", revision, f"{model}.onnx", sha256,
                 "tokens.txt", f"{model}.onnx.json", "README.md")


# These MMS snapshots use native-script character tokens, not uroman
# (CC BY-NC 4.0). Mimic3 uses the shared espeak-ng-data directory.
TTS_PACKS = {
    "tts-tl": mms("tl", "tgl", "f0594f259f7016a0ff00d5e72886f946e6ed6ae8edf1d9e78649f24d59c83ffb"),
    "tts-km": mms("km", "khm", "70acf4f024df6d6e742b6056d6e22e7632ebba8e11eab4e35a0d6f33bbf47189"),
    "tts-my": mms("my", "mya", "2dd0874209259565df110160dbad655bbb09855d8210882b640f0fc82bd4a42a"),
    "tts-gu": mimic3("gu", "gu_IN-cmu-indic_low", "adde0f7d14ad6e4080066c45cd0a5cbf923860da",
                     "172d7a76b3af77e6bc58667e7afc4f323640ddd2e5ac409f93af58a7e20070dc"),
    "tts-te": mms("te", "tel", "a8ec6093c0ec3c6dcb7edc0c4cd6c08e312cd3299b00d0aa4988d2a7fea2baa5"),
    "tts-mr": mms("mr", "mar", "046cecf7cca77680c9ca319953e777c8d0233ce78e9b55a47aa909edf87d99e8"),
    "tts-bn": mimic3("bn", "bn-multi_low", "17b1dfd307305470cbbf222a3c980be6c2e80c57",
                     "927e4421ae66647dfe2c30737608abbbbf0c91770829454676bfad9e03303e86"),
    "tts-ta": mms("ta", "tam", "c44055b2e7c5719ca26708f6eb03680b0f1bbf6fdcb0df6480478f872f1f6e34"),
    "tts-bo": mms("bo", "bod", "42f8b9f0d07be4404d2890ed756ecd546295f35b64901c4eb954d29277458228",
                  has_sample=False),
    # This voice is Cyrillic, not vertical Mongolian. Lowercase and map ө→ѳ,
    # ш→щ in application text; keep the publisher token file unmodified.
    "tts-mn": mms("mn", "mon", "53b6eff2ac8edec7d3b78bc4d58ca1c6cf122cf8315985201e7137886bb20d71"),
    "tts-ug": mms("ug", "uig-script_arabic", "291be670067d93b0e69d285e8b72fed97428789eefbdcf113d2a77a2e538e069"),
}
