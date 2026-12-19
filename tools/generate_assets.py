#!/usr/bin/env python3
"""Gera ícone, mipmaps e capturas Fastlane com Pillow."""
import pathlib
from PIL import Image, ImageDraw, ImageFont
ROOT = pathlib.Path(__file__).resolve().parent.parent
NAVY=(22,35,63); RED=(200,53,43); BG=(253,252,250); DARK=(16,22,35); CARD=(24,34,56); WHITE=(255,255,255); MUTED=(100,116,139)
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
def shot(name,title,lines,dark=False):
    img=Image.new("RGB",(1080,2160),DARK if dark else BG); d=ImageDraw.Draw(img)
    fg=WHITE if dark else NAVY; card=CARD if dark else WHITE
    img.paste(icon(300),(390,100))
    d.text((540,470),title,font=font(72,True),fill=fg,anchor="ma")
    y=620
    for line in lines:
        d.rounded_rectangle([80,y,1000,y+170],radius=28,fill=card)
        d.text((130,y+55),line,font=font(42,True),fill=fg)
        y+=220
    p=ROOT/"fastlane/metadata/android/pt-BR/images/phoneScreenshots"/name
    p.parent.mkdir(parents=True,exist_ok=True); img.save(p)
def main():
    base=ROOT/"fastlane/metadata/android/pt-BR/images"; base.mkdir(parents=True,exist_ok=True)
    icon(512).save(base/"icon.png")
    for folder,size in [("mipmap-mdpi",48),("mipmap-hdpi",72),("mipmap-xhdpi",96),("mipmap-xxhdpi",144),("mipmap-xxxhdpi",192)]:
        p=ROOT/"app/src/main/res"/folder; p.mkdir(parents=True,exist_ok=True); icon(size).save(p/"ic_launcher.png")
    shot("1.png","Leitor de Notícias",["Qualquer site","Ler e ouvir","Resumo e fonte"])
    shot("2.png","Meus sites",["Atualizar","Marcar lidas","Editar e remover"],True)
    shot("3.png","Suas notícias",["Imagens das notícias","Modo escuro","Notificações"])
if __name__=="__main__": main()
