#!/usr/bin/env python3
"""Render marketing tables/SEO/calculator data from the canonical app manifest.

No dependency/network requests. --check fails CI if any generated output drifts.
The live discovery snapshot is separate: metadata cannot silently change app defaults.
"""

from __future__ import annotations
import hashlib
import html
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BEGIN = "<!-- BEGIN GENERATED: website-models -->"
END = "<!-- END GENERATED: website-models -->"
FAMILIES = (
    "qwen",
    "deepseek",
    "gemma",
    "phi",
    "mistral",
    "llama",
    "muse",
    "beam",
    "nemotron",
    "jais",
    "bonsai",
    "lfm",
    "minicpm",
)
# Keep the static/offline cards aligned with releaseBrand() in model-catalog.js.
# Original model namespaces choose marks, never the GGUF publisher's account.
RELEASE_BRANDS = {
    "qwen": ("qwen", "Qwen"),
    "deepseek-ai": ("deepseek", "DeepSeek"),
    "meta-llama": ("llama", "Meta"),
    "meta-models": ("muse", "Meta"),
    "google": ("gemma", "Google"),
    "microsoft": ("phi", "Microsoft"),
    "mistralai": ("mistral", "Mistral AI"),
    "nvidia": ("nemotron", "NVIDIA"),
    "liquidai": ("lfm", "Liquid AI"),
    "openbmb": ("minicpm", "OpenBMB"),
    "prism-ml": ("bonsai", "PrismML"),
    "ifm": ("jais", "Jais"),
}


def policy(text: str) -> dict:
    body = text.split("export function getRecommendedModelIdForTotalRam", 1)[1].split("\n}", 1)[0]
    bands = [
        {"max": float(ram), "id": mid}
        for ram, mid in re.findall(r"if \(totalRamGb < ([\d.]+)\) return '([\w.-]+)'", body)
    ]
    default = re.findall(r"^[ \t]+return '([\w.-]+)'", body, re.M)
    if not bands or len(default) != 1:
        raise ValueError("Recommendation parser needs updating; do not ship a stale calculator")

    def number(name: str) -> float:
        return float(re.search(rf"export const {name} = ([\d.]+);", text).group(1))

    return {
        "ramBands": bands,
        "defaultId": default[0],
        "hardBudget": number("MEMORY_BUDGET_HARD"),
        "smallOverhead": number("MODEL_OVERHEAD_MULTIPLIER_BASE"),
        "largeOverhead": number("MODEL_OVERHEAD_MULTIPLIER_LARGE"),
    }


def family(model: dict) -> str:
    mid = model["id"]
    for name in FAMILIES:
        if mid.startswith(name):
            return name
    raise ValueError(f"Model {mid!r} needs an explicit website family icon")


def check_family_icons(models: list[dict]) -> None:
    """A new curated family must have a local icon before it can be published."""
    css = (ROOT / "website/styles.css").read_text()
    for name in {family(model) for model in models}:
        rule = re.search(rf"\.fam-{name}\s*\{{([^}}]+)\}}", css)
        asset = re.search(r"--fam-i:\s*url\((icons/[\w.-]+\.svg)\)", rule[1]) if rule else None
        if not asset or not (ROOT / "website" / asset[1]).is_file():
            raise ValueError(f"Family {name!r} needs a CSS rule and local SVG icon")


def rows(models: list[dict]) -> str:
    result = []
    for m in sorted(models, key=lambda m: (m["id"] != "qwen3-4b", -m["paramsBillions"], m["id"])):
        name, _, role = m["label"].partition(" (")
        role = role.rstrip(")") or "Chat"
        # Present a use case, not an absolute quality leaderboard.
        role = {
            "Best Quality": "Desktop chat",
            "Best Agent, Big Download": "Agent tasks · fast SSD",
            "Low RAM": "Low memory",
            "Light": "Lightweight chat",
        }.get(role, role)
        if m["id"].startswith("bonsai2-"):
            role = "Experimental · Prism runtime"
        roles = {
            "Everyday": "everyday",
            "Agent tasks · fast SSD": "agent",
            "Desktop chat": "desktop",
            "Multilingual": "multilingual",
            "Reasoning": "reasoning",
            "All-Rounder": "allrounder",
            "Coding": "coding",
            "Efficient": "efficient",
            "Balanced": "balanced",
            "Lightweight chat": "light",
            "Low memory": "lowram",
            "Experimental, text only": "experimental_text",
            "Experimental · Prism runtime": "experimental_prism",
        }
        role_key = roles.get(role)
        role_attr = f' data-i18n="catalog.role.{role_key}"' if role_key else ""
        if role_key:
            role = json.loads((ROOT / "website/i18n/en.json").read_text())[
                "catalog.role." + role_key
            ]
        url = m["url"].split("/resolve/", 1)[0]
        h = html.escape
        note = " resident*" if m["id"] == "qwen36-35b-a3b" else ""
        icon = f'<span class="model-fam fam-{family(m)}" aria-hidden="true"></span>'
        result.append(
            f'<tr data-model-id="{h(m["id"])}"><td>{icon}'
            f'<a href="{h(url)}" rel="noopener">{h(name)}</a></td><td{role_attr}>{h(role)}</td>'
            f"<td>{h(m['sizeLabel'].replace(' download', ''))}</td><td>~{m['ramGb']:g} GB{note}</td>"
            f"<td>{h(m['quantization'])}</td></tr>"
        )
    return "\n".join(result)


def release_brand(model: dict) -> tuple[str, str] | None:
    base = model.get("baseModel")
    match = re.fullmatch(r"([\w.-]+)/[\w.-]+", base) if isinstance(base, str) else None
    return RELEASE_BRANDS.get(match[1].lower()) if match else None


def release_cards(data: dict) -> str:
    cards = []
    for m in data["models"][:6]:
        h = html.escape
        license_text = "" if m["license"] in ("other", "see model card") else " · " + m["license"]
        brand = release_brand(m)
        icon = f'<span class="model-fam fam-{brand[0]}" aria-hidden="true"></span>' if brand else ""
        source = (brand[1] + " · " if brand else "") + "GGUF: " + m["sourceUrl"].split("/")[3]
        cards.append(
            f'<article class="release-model"><h3>{icon}<a href="{h(m["sourceUrl"])}" rel="noopener">{h(m["name"])}</a></h3>'
            f'<p class="release-spec">{m["downloadBytes"] / 1e9:.1f} GB · {h(m["quantization"])}</p>'
            f'<p class="release-date"><span data-i18n="catalog.published">Model released</span> {h(m["createdAt"][:10])}</p>'
            f'<p class="release-source">{h(source + license_text)}</p></article>'
        )
    return "\n".join(cards)


def main() -> int:
    check = "--check" in sys.argv
    raw = (ROOT / "shared/model-catalog.json").read_bytes()
    data = json.loads(raw)
    models = data["models"]
    check_family_icons(models)
    rec = policy((ROOT / "src/constants.ts").read_text())
    releases = json.loads((ROOT / "website/data/model-releases.json").read_text())
    ids = {m["id"] for m in models}
    if not all(b["id"] in ids for b in rec["ramBands"]) or rec["defaultId"] not in ids:
        raise ValueError("Recommendation refers to a missing model")
    output = {
        "version": data["version"],
        "catalogSha256": hashlib.sha256(raw).hexdigest(),
        "models": models,
        "recommendation": rec,
    }
    seed = json.dumps(releases, indent=2) + "\n"
    image_seed = (ROOT / "shared/image-model-catalog.json").read_text()
    speech_seed = (ROOT / "shared/speech-model-catalog.json").read_text()
    targets = {
        ROOT / "website/data/model-catalog.json": json.dumps(output, indent=2) + "\n",
        ROOT / "website/data/image-model-catalog.json": image_seed,
        ROOT
        / "apple/QuenderinKit/Sources/QuenderinKit/Resources/image-model-catalog.json": image_seed,
        ROOT / "android/app/src/main/assets/image-model-catalog.json": image_seed,
        ROOT / "website/data/speech-model-catalog.json": speech_seed,
        ROOT
        / "apple/QuenderinKit/Sources/QuenderinKit/Resources/speech-model-catalog.json": speech_seed,
        ROOT / "android/app/src/main/assets/speech-model-catalog.json": speech_seed,
        ROOT / "apple/QuenderinKit/Sources/QuenderinKit/Resources/model-releases.json": seed,
        ROOT / "android/app/src/main/assets/model-releases.json": seed,
    }
    for name in ["tell-me-more.html", "models.html"]:
        path = ROOT / "website" / name
        text = path.read_text()
        start, rest = text.split(BEGIN, 1)
        _, tail = rest.split(END, 1)
        text = start + BEGIN + "\n" + rows(models) + "\n" + END + tail
        text = re.sub(
            r'(<div class="release-models" data-release-list>).*?(</div>)',
            lambda m: m[1] + "\n" + release_cards(releases) + "\n" + m[2],
            text,
            flags=re.S,
        )
        text = re.sub(
            r'(<p class="release-status" data-release-status aria-live="polite">).*?(</p>)',
            lambda m: (
                m[1]
                + '<span data-i18n="catalog.saved">Saved snapshot</span> · '
                + releases["checkedAt"][:16].replace("T", " ")
                + " UTC"
                + m[2]
            ),
            text,
            flags=re.S,
        )
        schema = {
            "@context": "https://schema.org",
            "@type": "ItemList",
            "name": "Quenderin curated model catalog",
            "itemListElement": [
                {
                    "@type": "ListItem",
                    "position": i + 1,
                    "name": m["label"],
                    "url": m["url"].split("/resolve/", 1)[0],
                }
                for i, m in enumerate(models)
            ],
        }
        text = re.sub(
            r'(<script type="application/ld\+json" id="model-catalog-schema">).*?(</script>)',
            lambda m: m[1] + "\n" + json.dumps(schema) + "\n" + m[2],
            text,
            flags=re.S,
        )
        targets[path] = text
    stale = []
    for path, content in targets.items():
        if not path.exists() or path.read_text() != content:
            stale.append(str(path.relative_to(ROOT)))
            if not check:
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(content)
    if check and stale:
        print("Stale website catalog: " + ", ".join(stale) + ". Run npm run gen:website-catalog.")
        return 1
    print(f"Website catalog: {len(models)} models; calculator and SEO in sync.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
