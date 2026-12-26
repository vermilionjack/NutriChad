#!/usr/bin/env python3
"""Render iOS AppIcon from the Android adaptive icon with rsvg-convert + ImageMagick."""
import subprocess
from pathlib import Path
import xml.etree.ElementTree as ET


res = Path(__file__).resolve().parents[2] / "app/src/main/res"
dest = res.parents[3] / "iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon.png"
ns = "{http://schemas.android.com/apk/res/android}"
colors = {node.attrib["name"]: node.text for node in ET.parse(res / "values/colors.xml").getroot()}
path = ET.parse(res / "values/chad.xml").find("./string[@name='chad_path']").text
vector = ET.parse(res / "drawable/nutrichad.xml").getroot()
layer = vector.find("./group")
x, y = (layer.attrib[ns + key] for key in ("translateX", "translateY"))
vw, vh = (float(vector.attrib[ns + key]) for key in ("viewportWidth", "viewportHeight"))
# Android AdaptiveIconDrawable shows the inner 72 dp of its 108 dp source layers.
# iOS applies its own outer corner mask to the resulting square.
svg = f'''<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="{vw/6:g} {vh/6:g} {vw*2/3:g} {vh*2/3:g}">
  <rect x="0" y="0" width="{vw:g}" height="{vh:g}" fill="{colors['launcher_bg']}"/>
  <path d="{path}" fill="{colors['launcher_accent']}" fill-rule="evenodd" transform="translate({x} {y})"/>
</svg>'''
render = subprocess.run(["rsvg-convert"], input=svg.encode(), stdout=subprocess.PIPE, check=True).stdout
subprocess.run(["magick", "png:-", "-strip", f"PNG24:{dest}"], input=render, check=True)
