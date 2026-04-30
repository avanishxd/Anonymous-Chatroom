from __future__ import annotations

import re


POSITIVE_CONTEXT_WORDS = {
    "bro",
    "bruh",
    "lol",
    "lmao",
    "haha",
    "amazing",
    "awesome",
    "funny",
    "legend",
    "nice",
}

AGGRESSIVE_WORDS = {
    "idiot",
    "stupid",
    "hate",
    "kill",
    "dumb",
    "trash",
    "loser",
}


def normalize_slang(text: str) -> str:
    lowered = " ".join(text.lower().split())

    # "wtf" can be surprise in playful contexts.
    if "wtf" in lowered:
        if any(word in lowered for word in {"lol", "haha", "bro", "bruh"}) or "?" in lowered:
            lowered = re.sub(r"\bwtf\b", "surprised expression", lowered)
        else:
            lowered = re.sub(r"\bwtf\b", "angry expression", lowered)

    # "crazy" can be positive in friendly context ("bro you are crazy").
    if re.search(r"\bcrazy\b", lowered):
        if any(word in lowered for word in POSITIVE_CONTEXT_WORDS):
            lowered = re.sub(r"\bcrazy\b", "wildly impressive", lowered)
        elif any(word in lowered for word in AGGRESSIVE_WORDS):
            lowered = re.sub(r"\bcrazy\b", "unstable", lowered)

    return lowered
