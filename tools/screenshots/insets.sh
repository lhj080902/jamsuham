#!/usr/bin/env bash
# 화면 끝까지 그리기(edge-to-edge, v2.8.2 Ui.setupWindow) 확인: Play 판 release 빌드(R8 을 거친 것 = Play 에 올리는 AAB 와 같은 코드)를
# 안드로이드 버전마다(smoke.yml 의 insets 작업 — API 26~36) 에뮬레이터에 깔고 첫 화면·채팅(키보드 열고 닫기)·설정(위·아래)·어두운 화면·가로 화면을 찍는다.
# 보는 것: 내용이 상태바 아래에서 시작해 내비게이션바 위에서 끝나는지, 채팅 입력 칸이 키보드 바로 위에 있는지(가려지거나 두 번 띄워 빈 칸이 생기지 않는지),
#          밝은 화면·어두운 화면에서 바 아이콘이 보이는지(그림으로 사람이 본다), 앱이 죽거나 응답 없음(ANR)이 없는지.
# 어두운 화면은 세 가지: 앱 설정의 밝기 = 어둡게(기기는 밝게 — 테마와 앱 색이 다름), 기기 어두운 모드(cmd uimode night yes, 앱 = 폰 설정 따라),
#                        기기 어두운 모드 + 앱 설정 = 밝게 (다시 테마와 앱 색이 다름).
# 에뮬레이터 기본 언어가 영어라 영어 문구로 누른다 (smoke.sh 와 같은 도구 ui.py).
# 결과: shots/insets/*.png, log.txt (단계마다 잰 값 — 화면 크기, 상태바·내비게이션바·키보드 창의 자리, 맨 위·맨 아래 글자 자리, 입력 칸 자리, 끝에 요약),
#       values.txt (잰 값만), dumps/*.txt.gz (그 순간의 dumpsys window -a 원문), crash.txt (앱이 죽었으면 그 기록), logcat-w.txt (경고 이상)
# 못 누른 것은 "찾지 못함: …" 으로 적고 계속한다. 끝에 못 누른 것·앱 충돌·ANR 이 있으면 실패(종료 코드 1). "의심: …" 은 그림으로 확인할 것
set -u
OUT=shots/insets
PKG=kr.jamsuham.app
APK=${APK:-app/build/outputs/apk/play/release/app-play-release.apk}
HINT="Chat or /command"
# 안드로이드 기본 창(AlertDialog)의 버튼은 대문자로 바뀌어 보이므로 대소문자를 가리지 않는다
export UI_NOCASE=1
export PYTHONIOENCODING=utf-8
UI="python3 tools/screenshots/ui.py"
mkdir -p "$OUT/dumps"
LOG=$OUT/log.txt
: > "$LOG"
: > "$OUT/values.txt"
LAND=0

# 잰 값 계산 (python): measure <단계> <dumpsys 파일> <values.txt> [입력 칸 글자] / compare <values.txt>
PROBE=$(cat <<'PY'
import re
import sys

RECT = r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"
PKG = "kr.jamsuham.app"
# 창 장식이 바 뒤에 그리는 색 칸 (앱 내용이 아니다)
DECOR_IDS = ("android:id/statusBarBackground", "android:id/navigationBarBackground")


def nums(m):
    return tuple(int(v) for v in m.groups()) if m else None


def fmt(r):
    return "[%d,%d][%d,%d]" % r if r else "?"


def windows(text):
    """dumpsys window 의 창 목록에서 상태바·내비게이션바·키보드·앱 창의 자리와 보이는지.
    버전마다 적는 모양이 달라서 'mFrame=[..]'(10 이하)과 'frame=[..]'(11+) 둘 다 본다. 같은 종류는 위에 있는(먼저 나온) 창만"""
    blocks, title, cur = [], None, []
    for line in text.split("\n"):
        m = re.match(r"\s*Window #\d+ Window\{\S+ u\d+ (.+?)\}:\s*$", line)
        if m:
            if title is not None:
                blocks.append((title, cur))
            title, cur = m.group(1), []
        elif title is not None:
            cur.append(line)
    if title is not None:
        blocks.append((title, cur))
    found = {}
    for title, lines in blocks:
        name = title.split()[-1]
        if name == "StatusBar":
            kind = "status"
        elif re.fullmatch(r"NavigationBar\d*", name):
            kind = "nav"
        elif name == "InputMethod":
            kind = "ime"
        elif name.startswith(PKG + "/"):
            kind = "app"
        else:
            continue
        if kind in found:
            continue
        body = "\n".join(lines[:80])
        w = {
            "name": name,
            "frame": nums(re.search(r"(?:^|\s)(?:mFrame|frame)=" + RECT, body)),
            "given": nums(re.search(r"mGivenContentInsets=" + RECT, body)),
        }
        for key, pat in (("viewVis", r"mViewVisibility=(0x[0-9a-f]+)"), ("surface", r"mHasSurface=(\w+)"),
                         ("visible", r"\bisVisible=(\w+)"), ("onScreen", r"\bisOnScreen=(\w+)")):
            m = re.search(pat, body)
            w[key] = m.group(1) if m else None
        found[kind] = w
    return found


def sources(text):
    """안드로이드 11+ 의 인셋 자료(InsetsSource): 종류마다 서로 다른 (자리, visible) 를 몇 개.
    한 줄에 여러 개가 붙어 있는 곳(11 의 mRequestedInsetsState 등)이 있어서 'InsetsSource' 마다 잘라서 본다
    (줄 하나로 보면 키보드 종류에 상태바 자리를 붙이게 된다)"""
    out = {}
    for line in text.split("\n"):
        for s in re.split(r"(?=\bInsetsSource\b[ :])", line)[1:]:
            if re.search(r"ITYPE_IME\b|\btype=ime\b|\bmType=ime\b", s):
                kind = "ime"
            elif re.search(r"ITYPE_STATUS_BAR\b|\btype=statusBars\b|\bmType=statusBars\b", s):
                kind = "status"
            elif re.search(r"ITYPE_NAVIGATION_BAR\b|\btype=navigationBars\b|\bmType=navigationBars\b", s):
                kind = "nav"
            else:
                continue
            r = nums(re.search(r"(?<![A-Za-z])m?[Ff]rame=" + RECT, s))
            if not r:
                continue
            v = re.search(r"(?<![A-Za-z])m?[Vv]isible=(true|false)", s)
            item = (r, v.group(1) if v else "?")
            lst = out.setdefault(kind, [])
            if item not in lst and len(lst) < 4:
                lst.append(item)
    return out


def bar(kind, win, src):
    """상태바·내비게이션바가 앱에 주는 자리. 11+ 는 인셋 자료(제스처 내비게이션은 창이 126px 이어도 인셋은 63px,
    16 은 내비게이션바 창이 아니라 Taskbar 창이 준다), 10 이하는 그 창의 frame"""
    for r, v in src.get(kind, []):
        if v == "true" and r[2] > r[0] and r[3] > r[1]:
            return r, "인셋 자료"
    w = win.get(kind)
    if w and w["frame"]:
        return w["frame"], "창"
    return None, None


def ime_top(win, src):
    """키보드의 위 끝 y. 11+ 는 인셋 자료(앱이 받는 키보드 인셋이 이것으로 정해진다), 10 이하는 키보드 창 frame + mGivenContentInsets"""
    ime = src.get("ime", [])
    for r, v in ime:
        if v == "true" and r[3] > r[1]:
            return r[1], "인셋 자료"
    if ime:
        return None, None
    w = win.get("ime")
    if w and w["frame"] and w["viewVis"] in (None, "0x0") and w["surface"] != "false" and w["visible"] != "false":
        return w["frame"][1] + (w["given"][1] if w["given"] else 0), "키보드 창 frame + mGivenContentInsets"
    return None, None


def measure(step, path, values, hint):
    text = open(path, encoding="utf-8", errors="replace").read().replace("\r", "")
    win, src = windows(text), sources(text)
    parts = []
    for kind, label in (("app", "앱 창"), ("status", "상태바"), ("nav", "내비게이션바"), ("ime", "키보드 창")):
        w = win.get(kind)
        if not w:
            parts.append(label + " 없음")
            continue
        s = "%s %s" % (label, fmt(w["frame"]))
        if kind == "ime":
            s += " given=%s viewVis=%s surface=%s visible=%s" % (fmt(w["given"]), w["viewVis"], w["surface"], w["visible"])
        parts.append(s)
    print("[%s] 창: %s" % (step, " | ".join(parts)))
    if src:
        print("[%s] 인셋 자료: %s" % (step, " | ".join(
            "%s %s" % (k, ", ".join("%s visible=%s" % (fmt(r), v) for r, v in lst)) for k, lst in src.items())))
    sys.path.insert(0, "tools/screenshots")
    import ui
    root = ui.dump()
    if root is None:
        print("[%s] 화면을 읽지 못함" % step)
        return
    nodes = []
    for n in root.iter("node"):
        r = nums(re.match(RECT, n.get("bounds") or ""))
        if r and r[2] > r[0] and r[3] > r[1]:
            nodes.append((n, r))
    if not nodes:
        print("[%s] 화면에 아무것도 없음" % step)
        return
    screen = nodes[0][1]  # 맨 바깥 노드 = 창
    inner = [r for n, r in nodes if r != screen and n.get("resource-id") not in DECOR_IDS]
    texts = [((n.get("text") or n.get("content-desc") or "").replace("\n", " "), r) for n, r in nodes
             if (n.get("text") or n.get("content-desc") or "").strip()]
    vals = {}
    line = "[%s] 화면 %s" % (step, fmt(screen))
    if inner:
        vals.update(content_top=min(r[1] for r in inner), content_bottom=max(r[3] for r in inner),
                    content_left=min(r[0] for r in inner), content_right=max(r[2] for r in inner))
        line += " | 내용 범위 위 %(content_top)d 아래 %(content_bottom)d 왼쪽 %(content_left)d 오른쪽 %(content_right)d" % vals
    if texts:
        t1 = min(texts, key=lambda x: x[1][1])
        t2 = max(texts, key=lambda x: x[1][3])
        line += " | 맨 위 글자 '%s' %s | 맨 아래 글자 '%s' %s" % (t1[0][:24], fmt(t1[1]), t2[0][:24], fmt(t2[1]))
    print(line)
    st, st_how = bar("status", win, src)
    nv, nv_how = bar("nav", win, src)
    print("[%s] 바 자리: 상태바 %s (%s) | 내비게이션바 %s (%s)" % (step, fmt(st), st_how or "-", fmt(nv), nv_how or "-"))
    side = None
    if nv and nv[2] > nv[0] and nv[3] > nv[1]:
        side = "bottom" if nv[1] > 0 else ("right" if nv[0] > 0 else "left")
    marg = []
    if st and st[3] > st[1] and inner:
        vals["top_margin"] = vals["content_top"] - st[3]
        marg.append("상태바 아래 → 내용 위 %d" % vals["top_margin"])
    if inner:
        edge = nv[1] if side == "bottom" else screen[3]
        vals["bottom_margin"] = edge - vals["content_bottom"]
        marg.append("내용 아래 → %s %d" % ("내비게이션바 위" if side == "bottom" else "화면 아래 끝", vals["bottom_margin"]))
        if side == "right":
            vals["right_margin"] = nv[0] - vals["content_right"]
            marg.append("내용 오른쪽 → 내비게이션바 왼쪽 %d" % vals["right_margin"])
        elif side == "left":
            vals["left_margin"] = vals["content_left"] - nv[2]
            marg.append("내비게이션바 오른쪽 → 내용 왼쪽 %d" % vals["left_margin"])
    if marg:
        print("[%s] 여백(px): %s" % (step, ", ".join(marg)))
    if hint:
        edits = [(n, r) for n, r in nodes if n.get("class") == "android.widget.EditText"]
        e = next((r for n, r in edits if (n.get("text") or "").lower() == hint.lower()), None)
        if e is None and edits:
            e = edits[0][1]
        if e is None:
            print("찾지 못함: 입력 칸 (%s)" % step)
        else:
            vals["input_top"], vals["input_bottom"] = e[1], e[3]
            msg = "[%s] 입력 칸 %s" % (step, fmt(e))
            top, how = ime_top(win, src)
            if top is not None:
                vals["ime_top"] = top
                vals["gap_ime"] = top - e[3]
                msg += " | 키보드 위 끝 y=%d (%s) → 입력 칸 아래와의 거리 %d" % (top, how, vals["gap_ime"])
            else:
                msg += " | 키보드 안 보임"
            if side == "bottom":
                vals["gap_nav"] = nv[1] - e[3]
                msg += " | 내비게이션바 위와의 거리 %d" % vals["gap_nav"]
            print(msg)
    with open(values, "a", encoding="utf-8") as f:
        for k, v in vals.items():
            f.write("%s %s %d\n" % (step, k, v))


def compare(values):
    vals = {}
    for line in open(values, encoding="utf-8"):
        p = line.split()
        if len(p) == 3:
            vals.setdefault(p[0], {})[p[1]] = int(p[2])
    print("요약(px) — 단계: 위 여백(상태바 아래 → 내용) / 아래 여백(내용 → 내비게이션바, 없으면 화면 끝) / 오른쪽 여백(가로 화면)"
          " / 입력 칸 아래 → 키보드 / 입력 칸 아래 → 내비게이션바 / 입력 칸 위·아래")
    for step, v in vals.items():
        print("  %s: %s / %s / %s / %s / %s / %s" % (step, v.get("top_margin", "-"), v.get("bottom_margin", "-"),
              v.get("right_margin", "-"), v.get("gap_ime", "-"), v.get("gap_nav", "-"),
              "%d-%d" % (v["input_top"], v["input_bottom"]) if "input_top" in v else "-"))
    for step, v in vals.items():
        for k, label in (("top_margin", "내용이 상태바와 겹침"), ("bottom_margin", "내용이 내비게이션바(또는 화면 끝)와 겹침"),
                         ("right_margin", "내용이 오른쪽 내비게이션바와 겹침"), ("left_margin", "내용이 왼쪽 내비게이션바와 겹침")):
            if k in v and v[k] < 0:
                print("의심: %s %s (%d px)" % (step, label, v[k]))
        if "gap_ime" in v and v["gap_ime"] < 0:
            print("의심: %s 키보드가 입력 칸을 가림 (%d px)" % (step, v["gap_ime"]))
    # 키보드가 있을 때 입력 칸 아래 여백 = 없을 때(내비게이션바 위)의 여백이어야 한다 (두 번 띄우면 키보드 위에 빈 칸이 생긴다)
    ref = vals.get("03-chat-light", {}).get("gap_nav")
    for step, v in vals.items():
        if "gap_ime" in v and ref is not None:
            d = v["gap_ime"] - ref
            print("%s: %s 키보드 위 여백 %d px, 키보드가 없을 때(03) 내비게이션바 위 여백 %d px → 차이 %d"
                  % ("판단" if abs(d) <= 4 else "의심", step, v["gap_ime"], ref, d))
    a, b = vals.get("03-chat-light", {}), vals.get("05-chat-keyboard-closed", {})
    if "input_bottom" in a and "input_bottom" in b:
        print("%s: 키보드를 닫은 뒤 입력 칸 아래 끝 %d (열기 전 %d)"
              % ("판단" if a["input_bottom"] == b["input_bottom"] else "의심", b["input_bottom"], a["input_bottom"]))


if sys.argv[1] == "measure":
    measure(sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5] if len(sys.argv) > 5 else "")
elif sys.argv[1] == "compare":
    compare(sys.argv[2])
PY
)

note() { echo "$*" | tee -a "$LOG"; }
shot() { # shot <이름>
  sleep 1
  adb exec-out screencap -p > "$OUT/$1.png"
  echo "== $1: $($UI texts)" >> "$LOG"
  echo "shot $1"
}
tap() { $UI tap "$1" | tee -a "$LOG"; }
# 화면을 조금씩 내려 가며 찾아 누른다 (설정의 '화면' 칸은 연결 카드 아래라 첫 화면에 안 보인다, v2.10.0)
find_tap() {
  local i out w h
  read -r w h <<<"$(size_now)"
  for i in 1 2 3 4 5 6 7 8; do
    if out=$(UI_TRIES=1 $UI tap "$1"); then note "$out"; return 0; fi
    adb shell input swipe $((w / 2)) $((h * 7 / 10)) $((w / 2)) $((h * 45 / 100)) 300; sleep 1
  done
  note "찾지 못함: $1"
}
# 있으면 누르고 없으면 넘어간다 (기기에 따라 뜨기도 안 뜨기도 하는 창)
maybe() {
  local out
  if out=$(UI_TRIES=3 $UI tap "$1"); then note "$out"; else note "(없어서 넘어감) $1"; fi
}
focus() { adb shell dumpsys window 2>/dev/null | grep -m1 mCurrentFocus | tr -d '\r'; }
# measure <단계> [입력 칸 글자]: 그 순간의 창 자리(dumpsys window -a 원문은 dumps/ 에)와 화면 글자의 자리를 재서 log.txt 에 적는다
measure() {
  local f="$OUT/dumps/$1-window.txt"
  adb shell dumpsys window -a > "$f" 2>&1
  adb shell dumpsys input_method 2>/dev/null | tr -d '\r' | grep -m3 -E "mInputShown|mIsInputViewShown|mShowRequested" | sed "s/^ */[$1] 키보드 상태: /" >> "$LOG"
  python3 -c "$PROBE" measure "$1" "$f" "$OUT/values.txt" "${2:-}" 2>&1 | tee -a "$LOG"
  gzip -f "$f"
}
# 지금 화면 방향의 가로·세로 (wm size 는 세로 기준)
size_now() { if [ "$LAND" = 1 ]; then echo "$PH $PW"; else echo "$PW $PH"; fi; }
# 화면을 아래로 끝까지 내린다 (긴 설정 화면)
scroll_down() {
  local i w h
  read -r w h <<<"$(size_now)"
  for i in 1 2 3 4 5 6 7 8; do adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 250; sleep 0.6; done
  sleep 1
}
# 채팅 화면에서 키보드를 닫는다 (뒤로 가기 한 번). 키보드가 없었으면 "서버 목록으로 나갈까요?" 창이 뜨므로 머무르기
close_keyboard() {
  adb shell input keyevent KEYCODE_BACK
  sleep 2
  if $UI texts | grep -qi "Back to the server list"; then
    note "의심: 뒤로 가기가 키보드를 닫지 않고 나가기 창을 띄움 → Stay"
    tap "Stay"; sleep 1
  fi
}
# am start -W 는 30초까지만 기다린다: API 26 에서는 이미 떠 있는 서버 목록으로 보낼 때(--activity-clear-top, singleTop) 끝나지 않아 작업이 40분 제한에 걸렸다
to_main() {
  timeout 30 adb shell am start -W -n $PKG/.MainActivity --activity-clear-top > /dev/null || note "(am start -W 가 30초 안에 끝나지 않아 넘어감)"
  sleep 3
}
# 지금 찍히는 그림이 가로면 1, 세로면 0
is_land() { adb exec-out screencap -p | python3 -c 'import struct, sys; w, h = struct.unpack(">II", sys.stdin.buffer.read(24)[16:24]); print(1 if w > h else 0)'; }
# rotate <0|1> — 자동 회전을 끄고 돌린 뒤 그림이 그 방향이 될 때까지 기다린다.
# 처음에 한 번 꺼 둔 것으로는 모자랐다: API 28·34·36 에뮬레이터는 그 뒤에도 자동 회전(USER_ROTATION_FREE)이라 user_rotation 을 바꿔도 안 돌았다
# (smoke.sh 처럼 돌리기 바로 앞에서 끈다. 그래도 안 되면 한 번 더 + wm user-rotation)
rotate() {
  local want=$1 try i
  for try in 1 2; do
    adb shell settings put system accelerometer_rotation 0
    adb shell settings put system user_rotation "$want"
    [ "$try" = 2 ] && note "다시 돌림: wm user-rotation lock $want → $(adb shell wm user-rotation lock "$want" 2>&1 | tr -d '\r' | head -1)"
    for i in 1 2 3 4 5 6 7 8 9 10; do
      sleep 1
      if [ "$(is_land)" = "$want" ]; then
        LAND=$want
        note "화면 방향 $want ($try 번째, ${i}초 — 자동 회전 $(adb shell settings get system accelerometer_rotation | tr -d '\r'))"
        sleep 2
        return 0
      fi
    done
  done
  LAND=$(is_land)
  note "찾지 못함: 화면 방향 $want (자동 회전 $(adb shell settings get system accelerometer_rotation | tr -d '\r'), user_rotation $(adb shell settings get system user_rotation | tr -d '\r'))"
  return 1
}
# 서버 목록의 체험 서버를 눌러 채팅 화면을 연다 (세로 화면)
open_chat() {
  tap "Demo server"; sleep 4
  case "$(focus)" in *ChatActivity*) ;; *) note "찾지 못함: 채팅 화면 ($(focus))";; esac
}
# keyboard_off <단계> — 채팅 화면에 들어가자마자 키보드가 저절로 떠 있으면(API 26: adjustResize 창에서 입력 칸에 초점이 가면 띄운다)
# 그 모습을 <단계> 로 찍고 재어 둔 뒤 닫는다 (뒤의 '키보드 없는' 그림·값이 정말 키보드 없이 찍히게)
keyboard_off() {
  if adb shell dumpsys input_method 2>/dev/null | grep -q "mInputShown=true"; then
    note "키보드가 저절로 떠 있음 → $1 로 찍고 닫음"
    shot "$1"
    measure "$1" "$HINT"
    close_keyboard
  fi
}

adb root > /dev/null 2>&1; sleep 2; adb wait-for-device
SDK=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
read -r PW PH <<<"$(adb shell wm size | tr -d '\r' | tail -1 | sed -E 's/.*: *([0-9]+)x([0-9]+).*/\1 \2/')"
note "기기: API $SDK (안드로이드 $(adb shell getprop ro.build.version.release | tr -d '\r')), $(adb shell getprop ro.product.model | tr -d '\r'), 화면 ${PW}x${PH}, $(adb shell wm density | tr -d '\r' | tr '\n' ' ')"
note "내비게이션 방식(navigation_mode — 0 = 버튼 3개, 1 = 버튼 2개, 2 = 제스처, 10 이상만): $(adb shell settings get secure navigation_mode 2>&1 | tr -d '\r')"
# 하드웨어 키보드가 있다고 여겨도 화면 키보드를 띄운다
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 0
note "자동 회전(accelerometer_rotation, 방금 0 으로): $(adb shell settings get system accelerometer_rotation | tr -d '\r')"
adb logcat -c
adb install -r "$APK" 2>&1 | tee -a "$LOG"

# ---------------------------------------------------------------- 1. 처음 켰을 때의 화면과 목록 (기기 밝게, 앱 = 폰 설정 따라)
timeout 60 adb shell am start -W -n $PKG/.MainActivity > /dev/null || note "(am start -W 가 60초 안에 끝나지 않아 넘어감)"
sleep 6
shot "00-start"
measure "00-start"
tap "Get started"
sleep 3
# 약관에 동의한 뒤에 알림 권한을 묻는다 (안드로이드 13+)
maybe "Allow"
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2> /dev/null
sleep 2
shot "01-main-light"
measure "01-main-light"

# ---------------------------------------------------------------- 2. 체험 서버 → 채팅 화면
tap "Try without signing in"
sleep 5
shot "02-list"
tap "Start"
sleep 18 # 접속 + 채팅이 다 올라올 때까지 (좁은 화면은 채팅 화면이 바로 열린다)
case "$(focus)" in *ChatActivity*) ;; *) note "채팅 화면이 아님 → 서버를 누름: $(focus)"; open_chat;; esac
keyboard_off "03a-chat-auto-keyboard"
shot "03-chat-light"
measure "03-chat-light" "$HINT"

# ---------------------------------------------------------------- 3. 키보드: 입력 칸이 키보드 바로 위에 (가리지도, 두 번 띄우지도 않게)
tap "$HINT"
sleep 3
shot "04-chat-keyboard"
measure "04-chat-keyboard" "$HINT"
close_keyboard
shot "05-chat-keyboard-closed"
measure "05-chat-keyboard-closed" "$HINT"

# ---------------------------------------------------------------- 4. 설정 (위, 맨 아래)
to_main
tap "⚙ Settings"
sleep 3
shot "06-settings-top"
measure "06-settings-top"
# 열자마자 키보드가 뜨면 안 된다 (안드로이드 8 은 첫 글 칸 = 연결 코드에 초점을 준다)
if adb shell dumpsys input_method 2>/dev/null | grep -q "mInputShown=true"; then note "찾지 못함: 키보드 없이 열린 설정 화면"; fi
scroll_down
shot "07-settings-bottom"
measure "07-settings-bottom"
adb shell input keyevent KEYCODE_BACK
sleep 2

# ---------------------------------------------------------------- 5. 앱 설정의 밝기 = 어둡게 (기기는 밝게 → 테마와 앱 색이 다를 때의 바 아이콘)
tap "⚙ Settings"; sleep 3
find_tap "Dark"; sleep 3
shot "08-settings-dark-app"
measure "08-settings-dark-app"
adb shell input keyevent KEYCODE_BACK; sleep 3
shot "09-main-dark-app"
measure "09-main-dark-app"
open_chat
keyboard_off "10a-chat-auto-keyboard-dark-app"
shot "10-chat-dark-app"
measure "10-chat-dark-app" "$HINT"
tap "$HINT"; sleep 3
shot "11-chat-keyboard-dark-app"
measure "11-chat-keyboard-dark-app" "$HINT"
close_keyboard
to_main
tap "⚙ Settings"; sleep 3
# 밝기 줄의 "Follow system" (언어 줄에도 같은 글자가 있고 밝기 줄이 위에 있다)
find_tap "Follow system"; sleep 3
adb shell input keyevent KEYCODE_BACK; sleep 3

# ---------------------------------------------------------------- 6. 기기 어두운 모드 (앱 = 폰 설정 따라). 9 이하에서는 안 될 수 있다 → 그림으로 확인
note "cmd uimode night yes: $(adb shell cmd uimode night yes 2>&1 | tr -d '\r' | tr '\n' ' ')"
sleep 4
note "지금 밤 모드: $(adb shell cmd uimode night 2>&1 | tr -d '\r' | tr '\n' ' ')"
to_main
sleep 1
shot "12-main-dark-system"
measure "12-main-dark-system"
open_chat
keyboard_off "13a-chat-auto-keyboard-dark-system"
shot "13-chat-dark-system"
measure "13-chat-dark-system" "$HINT"
to_main

# ---------------------------------------------------------------- 7. 가로 화면 (서버 목록 + 채팅 두 칸, 설정) — 내비게이션바가 옆으로 간다
rotate 1
shot "14-land-main"
measure "14-land-main" "$HINT"
tap "⚙ Settings"; sleep 3
shot "15-land-settings-top"
measure "15-land-settings-top"
scroll_down
shot "16-land-settings-bottom"
measure "16-land-settings-bottom"
adb shell input keyevent KEYCODE_BACK; sleep 2
rotate 0
shot "17-portrait-again"
measure "17-portrait-again"

# ---------------------------------------------------------------- 8. 기기 어두운 모드 + 앱 설정 = 밝게 (다시 테마와 앱 색이 다를 때)
tap "⚙ Settings"; sleep 3
find_tap "Light"; sleep 3
adb shell input keyevent KEYCODE_BACK; sleep 3
shot "18-main-light-app-dark-system"
measure "18-main-light-app-dark-system"
open_chat
keyboard_off "19a-chat-auto-keyboard-light-app-dark-system"
shot "19-chat-light-app-dark-system"
measure "19-chat-light-app-dark-system" "$HINT"
to_main
adb shell cmd uimode night no > /dev/null 2>&1

# ---------------------------------------------------------------- 끝: 앱 충돌·응답 없음, 요약
adb logcat -d -b crash > "$OUT/crash.txt" 2>&1
adb logcat -d -v time '*:W' > "$OUT/logcat-w.txt" 2>&1
crash=$(grep -c "$PKG" "$OUT/crash.txt")
anr=$(grep -c "ANR in $PKG" "$OUT/logcat-w.txt")
python3 -c "$PROBE" compare "$OUT/values.txt" 2>&1 | tee -a "$LOG"
miss=$(grep -c '^찾지 못함' "$LOG")
sus=$(grep -c '^의심' "$LOG")
verdict="통과"
if [ "$miss" -ne 0 ] || [ "$crash" -ne 0 ] || [ "$anr" -ne 0 ]; then verdict="실패"; fi
note "판정: $verdict — API $SDK, 못 누른 것 $miss, 앱 충돌 기록 $crash 줄, ANR $anr, 의심(그림으로 볼 것) $sus"
grep -E '^(찾지 못함|의심)' "$LOG"
ls -la "$OUT"
[ "$verdict" = "통과" ]
