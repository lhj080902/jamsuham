#!/usr/bin/env python3
"""앱이 그린 서버 창에서 칸의 자리를 화면의 자리로 바꿔 누르고 색을 본다 (window.sh 가 씀). 창은 시험 서버 장면 window 의 것: 그림의 왼쪽 위가 (8, 4), 크기 240×126 칸.

  window.py tap <x> <y>               그 칸을 누른다
  window.py hold <x> <y>              길게 누른다
  window.py color <x> <y> <r,g,b>     그 칸이 그 색이 될 때까지 기다린다 (10초. 안 되면 1)

환경 변수 ZOOM="<x> <y>": 그 칸을 눌러 2.5배로 커진 뒤의 자리로 (core 의 WindowZoom.to 와 같은 셈)
"""
import os
import re
import subprocess
import sys
import time

import ui

X0, Y0, W, H = 8, 4, 240, 126


def area():
    """그림 칸의 네모 (화소)"""
    root = ui.dump()
    for n in (root.iter("node") if root is not None else []):
        if (n.get("content-desc") or "").startswith("서버가 보낸 창 그림"):
            return list(map(int, re.findall(r"\d+", n.get("bounds"))))
    return None


def density():
    out = subprocess.run(["adb", "shell", "wm", "density"], capture_output=True, text=True).stdout
    return int(re.findall(r"\d+", out)[-1]) / 160


def spot(x, y):
    """칸 → 화면의 화소"""
    box = area()
    if box is None:
        return None
    k = density()
    room = ((box[2] - box[0]) / k, (box[3] - box[1]) / k)
    fit = min(room[0] / W, room[1] / H, 3.0)
    out = []
    zoom = list(map(float, os.environ.get("ZOOM", "").split()))
    for i, (v, start, cells) in enumerate(((x, X0, W), (y, Y0, H))):
        at, z = (room[i] - cells * fit) / 2, 1
        if zoom:
            z = 2.5
            size = cells * fit * z
            at = room[i] / 2 - (zoom[i] - start) * fit * z
            at = (room[i] - size) / 2 if size <= room[i] else min(0, max(room[i] - size, at))
        out.append(round(box[i] + (at + (v - start) * fit * z) * k))
    return out


def main():
    cmd, x, y = sys.argv[1], float(sys.argv[2]), float(sys.argv[3])
    end = time.time() + 10
    while True:
        at = spot(x, y)
        if cmd == "color":
            want = list(map(int, sys.argv[4].split(",")))
            got = list(ui.region(at[0], at[1], at[0] + 1, at[1] + 1) or b"")[:3] if at else None
            if got and all(abs(a - b) <= 6 for a, b in zip(got, want)):
                print(f"색 확인: ({x:g}, {y:g}) = {got}")
                return 0
            if time.time() > end:
                print(f"실패: ({x:g}, {y:g}) 의 색이 {want} 이 아니라 {got}" if at else "실패: 창 그림이 없음")
                return 1
        elif at:
            subprocess.run(["adb", "shell", "input", "swipe", *map(str, at), *map(str, at), "900"] if cmd == "hold" else ["adb", "shell", "input", "tap", *map(str, at)])
            print(f"{cmd} 창의 ({x:g}, {y:g}) = 화면 {at}")
            return 0
        elif time.time() > end:
            print("실패: 창 그림이 없음")
            return 1
        time.sleep(0.5)


if __name__ == "__main__":
    sys.exit(main())
