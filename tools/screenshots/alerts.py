#!/usr/bin/env python3
"""adb shell dumpsys notification --noredact 를 받아, 지금 떠 있는 이 앱의 알림을 한 줄에 하나씩 찍는다.

  … | python3 alerts.py [패키지]      채널|제목|글|작은 글|쌓인 글 수   (묶음의 머리는 묶음|채널|표)
"""
import re
import sys

pkg = sys.argv[1] if len(sys.argv) > 1 else "kr.jamsuham.app"
out = sys.stdin.read().replace("\r", "")
# 떠 있는 것은 "Notification List:" 아래의 NotificationRecord( … ) 들이다. 지나간 것은 뒤쪽에 다른 모양으로 나온다
shown = out.split("Notification List:", 1)[-1]
for record in re.split(r"\n\s*NotificationRecord\(", shown)[1:]:
    head = record.split("\n", 1)[0]
    if f"pkg={pkg} " not in head:
        continue

    def field(name):
        m = re.search(r"^\s*android\." + name + r"=\w+(?:\[\])? \((.*?)\)$", record, re.M | re.S)
        return m.group(1).replace("\n", " ") if m else ""

    channel = re.search(r"channel=(\w+)", head)
    flags = re.search(r"flags=([\w|]+)", head).group(1)  # 0x710 또는 AUTO_CANCEL|GROUP_SUMMARY
    if "GROUP_SUMMARY" in flags or (flags.startswith("0x") and int(flags, 16) & 0x200):
        print("|".join(["묶음", channel.group(1) if channel else "?", re.search(r" tag=(.*?) importance=", head).group(1)]))
        continue
    print("|".join([channel.group(1) if channel else "?", field("title"), field("text"), field("subText"), field("messages")]))
