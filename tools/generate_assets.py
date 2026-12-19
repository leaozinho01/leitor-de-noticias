#!/usr/bin/env python3
"""Gera ícone e mipmaps; capturas Fastlane são prints reais do aparelho."""
import base64
import pathlib
from PIL import Image, ImageDraw, ImageFont
ROOT = pathlib.Path(__file__).resolve().parent.parent
NAVY=(22,35,63); RED=(200,53,43); WHITE=(255,255,255)
def font(size,bold=False):
    for n in ["/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf" if bold else "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"]:
        try: return ImageFont.truetype(n,size)
        except OSError: pass
    return ImageFont.load_default()
def icon(size=512):
    img=Image.new("RGB",(size,size),NAVY); d=ImageDraw.Draw(img); s=size/512
    d.rounded_rectangle([105*s,80*s,407*s,432*s],radius=30*s,fill=WHITE)
    d.rectangle([105*s,80*s,407*s,150*s],fill=RED)
    d.text((256*s,115*s),"NOTÍCIAS",font=font(max(10,int(34*s)),True),fill=WHITE,anchor="mm")
    for i,w in enumerate([230,230,160]):
        y=(195+i*58)*s; d.rounded_rectangle([140*s,y,(140+w)*s,y+28*s],radius=14*s,fill=NAVY)
    d.ellipse([330*s,330*s,430*s,430*s],fill=RED)
    return img
def main():
    for locale in ["pt-BR","en-US"]:
        base=ROOT/"fastlane/metadata/android"/locale/"images"; base.mkdir(parents=True,exist_ok=True)
        icon(512).save(base/"icon.png")
        shots=base/"phoneScreenshots"; shots.mkdir(parents=True,exist_ok=True)
        for n in ["1","2","3"]:
            (shots/f"{n}.png").unlink(missing_ok=True)
            data=base64.b64decode((ROOT/"tools/screenshots"/f"{n}.jpg.b64").read_text())
            (shots/f"{n}.jpg").write_bytes(data)
    for folder,size in [("mipmap-mdpi",48),("mipmap-hdpi",72),("mipmap-xhdpi",96),("mipmap-xxhdpi",144),("mipmap-xxxhdpi",192)]:
        p=ROOT/"app/src/main/res"/folder; p.mkdir(parents=True,exist_ok=True); icon(size).save(p/"ic_launcher.png")
if __name__=="__main__": main()
