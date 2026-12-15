import csv
import html
import io
import math
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
import cairosvg

CAT = Path("composeApp/src/commonMain/composeResources/files/catalogue")
OUT = Path("audit-output")
OUT.mkdir(exist_ok=True)
def read(name, key):
    with (CAT / name).open(encoding="utf-8", newline="") as stream:
        return {r[key]: r for r in csv.DictReader(stream, delimiter="\t")}
inks = read("airline-brand-ink.tsv", "mark_sha")
tones = read("airline-brand-tone.tsv", "mark_sha")
quality = read("airline-brand-quality.tsv", "mark_sha")
rasters = read("airline-brand-rasters.tsv", "slug")
ids = read("airline-brand-identities.tsv", "slug") | read("airline-brand-extra-identities.tsv", "slug")
excluded = set((CAT / "airline-non-passenger-slugs.txt").read_text().splitlines())
by_sha = {}
for slug, row in ids.items():
    if slug not in excluded:
        by_sha.setdefault(row["mark_sha"], row)
assert len(by_sha) == 256
BG = "#111827"
FG = "#E8EBF5"
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
def badge(sha, dpr):
    q, ink, tone = quality[sha], inks[sha], tones[sha]
    aspect = int(ink["width"]) / int(ink["height"])
    vector = bool(q["vector_sha256"])
    compact = vector and aspect < 1.8
    wd = 48 if compact else (144 if aspect >= 12 else min(112, max(56, aspect*30+12)) if aspect >= 1.8 else 40)
    ht = 48 if compact else 40
    pad = 4 if compact else 5
    width, height = round(wd*dpr), ht*dpr
    inner_w, inner_h = width - 2*pad*dpr, height - 2*pad*dpr
    matte = {"N": BG, "L": "#B8C2D0", "D": "#202A3E"}[tone["dark"]]
    if sha == "220df903291006f6913b9915f50e75aec55880a8" and tone["dark"] == "L":
        matte = "#DCE3ED"
    img = Image.new("RGBA", (width,height), BG)
    ImageDraw.Draw(img).rounded_rectangle((0,0,width-1,height-1),radius=12*dpr,fill=matte)
    if vector:
        lines = (CAT/"airline-vectors"/(sha+".tsv")).read_text().splitlines()
        w,h,x,y = map(float,lines[1].split("\t"))
        scale = min(inner_w/w,inner_h/h)
        aw,ah = max(1,round(w*scale)),max(1,round(h*scale))
        paths = []
        for line in lines[3:]:
            fill, rule, path = line.split("\t")
            paths.append(f'<path fill="{fill}" fill-rule="{rule}" d="{html.escape(path, quote=True)}"/>')
        svg = f'<svg xmlns="http://www.w3.org/2000/svg" width="{aw}" height="{ah}" viewBox="{x} {y} {w} {h}">' + "".join(paths) + "</svg>"
        art = Image.open(io.BytesIO(cairosvg.svg2png(bytestring=svg.encode()))).convert("RGBA")
    else:
        folder = "airline-hd" if q["hd_sha256"] else "airline-marks"
        art = Image.open(CAT/folder/(sha+".png")).convert("RGBA")
        if folder == "airline-marks":
            l,t,w,h = (int(ink[k]) for k in ("left","top","width","height"))
            art = art.crop((l,t,l+w,t+h))
        w,h = art.size
        scale = min(inner_w/w,inner_h/h,1.0)
        aw,ah = max(1,round(w*scale)),max(1,round(h*scale))
        art = art.resize((aw,ah),Image.Resampling.LANCZOS)
        if tone["shape"] == "circle":
            # Clip like the runtime; original pixels are untouched.
            mask = Image.new("L", art.size)
            ImageDraw.Draw(mask).ellipse((0,0,aw-1,ah-1),fill=255)
            from PIL import ImageChops
            art.putalpha(ImageChops.multiply(art.getchannel("A"),mask))
    img.alpha_composite(art,((width-art.width)//2,(height-art.height)//2))
    return img
entries = sorted(by_sha.items(), key=lambda p:p[1]["name"].casefold())
label = ImageFont.truetype(FONT, 15)
small = ImageFont.truetype(FONT, 12)
heading = ImageFont.truetype(FONT, 20)
for page, start in enumerate(range(0,len(entries),32),1):
    part = entries[start:start+32]
    cols,cw,ch = 3,600,183
    rows = math.ceil(len(part)/cols)
    canvas = Image.new("RGB",(cols*cw,rows*ch+52),BG)
    draw = ImageDraw.Draw(canvas)
    draw.text((16,12),f"Tripventory · actual packaged artwork · {start+1}–{start+len(part)} of {len(entries)} · left 1× / right 3× · offline preview, not app screenshots",font=heading,fill=FG)
    for i,(sha,row) in enumerate(part):
        x,y=(i%cols)*cw,(i//cols)*ch+52
        draw.line((x,y,x+cw,y),fill="#343D52")
        name=row["name"]+" ("+(row["iata"] or row["icao"])+")"
        if draw.textlength(name,font=label)>cw-20:
            while draw.textlength(name+"…",font=label)>cw-20: name=name[:-1]
            name+="…"
        draw.text((x+10,y+6),name,font=label,fill=FG)
        draw.text((x+10,y+30),"1×",font=small,fill="#A8B1C0")
        draw.text((x+168,y+30),"3×",font=small,fill="#A8B1C0")
        a,b=badge(sha,1),badge(sha,3)
        canvas.paste(a,(x+10,y+50))
        canvas.paste(b,(x+164,y+39))
    canvas.save(OUT/f"asset-audit-{page:02}.png",optimize=True)
print(f"Rendered all {len(entries)} unique installed marks at 1x and 3x; {len(list(OUT.glob('*.png')))} sheets")
