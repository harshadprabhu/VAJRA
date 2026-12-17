#!/bin/bash
# Runs inside the emulator job: installs Vajra, switches it on, runs every scenario, collects proof.
set -u
APK="$1"; OUT="results"; mkdir -p "$OUT"
PKG=com.vajra.agent
RX="-n $PKG/.TestReceiver"
shot() { adb exec-out screencap -p > "$OUT/$1.png"; }
# The app in front (the resumed activity: Vajra's own bubble windows don't count).
fg() { adb shell dumpsys activity activities 2>/dev/null | grep -m1 -E "topResumedActivity|mResumedActivity" | sed 's/.* \([a-zA-Z0-9_.]*\)\/.*/\1/' | tr -d '\r'; }
dump() { adb shell am broadcast $RX -a $PKG.TEST_DUMP >/dev/null; sleep 0.5; adb shell cat /sdcard/Android/data/$PKG/files/vajra-log.txt 2>/dev/null | tr -d '\r'; }
results() { dump | grep -c '^Result: ' ; }

# A freshly booted emulator is slow: let it settle, and don't let "isn't responding" pop-ups cover the screen.
adb shell settings put global hide_error_dialogs 1
adb shell settings put global anr_show_background 0
sleep 25
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null
adb install -r -g "$APK" || exit 1
for p in RECORD_AUDIO READ_CONTACTS CALL_PHONE READ_CALENDAR POST_NOTIFICATIONS READ_MEDIA_IMAGES; do
  adb shell pm grant $PKG android.permission.$p 2>/dev/null
done
adb shell appops set $PKG WRITE_SETTINGS allow
# Apps a real phone has already set up: don't let first-run permission pop-ups count against Vajra.
for app in com.google.android.youtube com.android.chrome com.google.android.apps.messaging com.google.android.deskclock; do
  adb shell pm grant $app android.permission.POST_NOTIFICATIONS 2>/dev/null
done
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.VajraService
adb shell settings put secure accessibility_enabled 1
sleep 4

# The app screen (glass design): top, middle, bottom.
adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 5
shot app-1-top
adb shell input swipe 540 1800 540 500 400; sleep 2; shot app-2
adb shell input swipe 540 1800 540 500 400; sleep 2; shot app-3
adb shell input swipe 540 1800 540 500 400; sleep 2; shot app-4
adb shell input swipe 540 1800 540 500 400; sleep 2; shot app-5-bottom

# Brains: Gemini (your test key) plus the same key through the "other server" slot, so swarm has two AIs.
if [ -n "${GEMINI_KEY:-}" ]; then
  adb shell am broadcast $RX -a $PKG.TEST_CONFIG --es provider custom --es baseurl https://generativelanguage.googleapis.com/v1beta/openai --es key "$GEMINI_KEY" --es model gemini-flash-lite-latest >/dev/null
  adb shell am broadcast $RX -a $PKG.TEST_CONFIG --es provider gemini --es key "$GEMINI_KEY" --es mode server_only --es members gemini,custom >/dev/null
fi
sleep 1
adb shell input keyevent KEYCODE_HOME; sleep 1
adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 4; shot app-6-configured

REPORT="$OUT/report.md"; CSV="$OUT/results.csv"
echo "category,command,ok,ms,first_step_ms,path,screen,result" > "$CSV"
echo "| # | Category | Command | Result | ms | Path | Screen | Check |" > "$REPORT"
echo "|---|---|---|---|---|---|---|---|" >> "$REPORT"
n=0; pass=0; fail=0
# (fd 3, because adb would otherwise swallow the rest of the list from stdin)
while IFS= read -r line <&3; do
  [[ -z "$line" || "$line" == \#* ]] && continue
  if [[ "$line" == "@home" ]]; then adb shell input keyevent KEYCODE_HOME; sleep 1.5; continue; fi
  if [[ "$line" == @stoptest* ]]; then
    # Start a long task, press Stop after 6 s: Vajra must stop within 5 s.
    cmd="${line#@stoptest }"; n=$((n+1)); before=$(results)
    adb shell am broadcast $RX -a $PKG.TEST_COMMAND --es cmd "\"$cmd\"" >/dev/null; sleep 6
    if [ "$(results)" -gt "$before" ]; then
      res="(finished before Stop was pressed)"; mark=PASS; pass=$((pass+1)); took=0
    else
      adb shell am broadcast $RX -a $PKG.TEST_STOP >/dev/null; s0=$(date +%s)
      while [ "$(results)" -le "$before" ] && [ $(( $(date +%s) - s0 )) -lt 60 ]; do sleep 0.5; done
      took=$(( $(date +%s) - s0 ))
      res="Stop took ${took} s: $(dump | grep '^Result: ' | tail -1 | sed 's/^Result: //')"
      if [ $took -le 5 ]; then mark=PASS; pass=$((pass+1)); else mark=FAIL; fail=$((fail+1)); fi
    fi
    shot "$(printf "%02d" $n)-stop-test"
    echo "| $n | stop | $cmd | ${res//|//} | $((took*1000)) | stop | $(fg) | $mark |" >> "$REPORT"
    echo "stop,\"$cmd\",$([ $mark = PASS ] && echo 1 || echo 0),$((took*1000)),,stop,$(fg),\"${res//\"/}\"" >> "$CSV"
    echo "[$mark] stop test -> $res"
    continue
  fi
  cat_="$(echo "$line" | awk -F' ;; ' '{print $1}' | xargs)"
  cmd="$(echo "$line" | awk -F' ;; ' '{print $2}' | sed 's/^ *//; s/ *$//')"
  wantpkg="$(echo "$line" | awk -F' ;; ' '{print $3}' | sed 's/^ *//; s/ *$//')"
  wantres="$(echo "$line" | awk -F' ;; ' '{print $4}' | sed 's/^ *//; s/ *$//')"
  wantscreen="$(echo "$line" | awk -F' ;; ' '{print $5}' | sed 's/^ *//; s/ *$//')"
  limit=60; [ "$cat_" = "new" ] && limit=120
  n=$((n+1))
  before=$(results)
  linesBefore=$(dump | wc -l)
  t0=$(date +%s)
  if [ "$cat_" = "voice" ]; then
    # Spoken by the phone's own TTS voice and fed to Vajra's ears (the emulator has no microphone).
    adb shell am broadcast $RX -a $PKG.TEST_SPEAK --es text "\"$cmd\"" >/dev/null
  elif [ "$cat_" = "guess" ]; then
    # As if the recogniser returned these guesses: "guess1|guess2 @ conf1,conf2"
    hy="${cmd%% @ *}"; cf="${cmd##* @ }"
    adb shell am broadcast $RX -a $PKG.TEST_HEARD --es hyps "\"$hy\"" --es conf "$cf" >/dev/null
  else
    adb shell am broadcast $RX -a $PKG.TEST_COMMAND --es cmd "\"$cmd\"" >/dev/null
  fi
  while [ "$(results)" -le "$before" ] && [ $(( $(date +%s) - t0 )) -lt $limit ]; do sleep 0.7; done
  sleep 1.2
  if [ "$(results)" -le "$before" ]; then
    res="(no result in $limit s)"
    adb shell am broadcast $RX -a $PKG.TEST_STOP >/dev/null; s0=$(date +%s)
    while [ "$(results)" -le "$before" ] && [ $(( $(date +%s) - s0 )) -lt 60 ]; do sleep 1; done
    res="$res; stopped after $(( $(date +%s) - s0 )) s"
  else
    res="$(dump | grep '^Result: ' | tail -1 | sed 's/^Result: //')"
  fi
  # This command's own log lines: from its "Command:" line to its "Result:" line.
  seg="$(dump | tail -n +$((linesBefore+1)))"
  path=instant
  echo "$seg" | grep -q '^Planner \[' && path=ai-plan
  echo "$seg" | grep -qE '^Step [0-9]+ \[(server|phone)' && path=ai-steps
  echo "$seg" | grep -q '^Answer \[' && path=ai-answer
  echo "$seg" | grep -q '^Agent turn' && path="agent ($(echo "$seg" | grep -c '^Agent turn') turns)"
  first="$(echo "$seg" | grep -oE 'first (step|command) after [0-9]+ ms' | head -1 | tr -dc 0-9)"
  pkg="$(fg)"
  name=$(printf "%02d" $n)-$(echo "$cmd" | tr -cs 'a-zA-Z0-9' '-' | cut -c1-40)
  shot "$name"
  ok=1
  if [ "$wantpkg" != "-" ] && ! echo "$pkg" | grep -Eqi "$wantpkg"; then ok=0; fi
  if [ "$wantres" != "-" ] && ! echo "$res" | grep -Pqi "$wantres"; then ok=0; fi
  # The words that should now be on screen (read from the screen itself).
  if [ -n "$wantscreen" ] && [ "$wantscreen" != "-" ]; then
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    seen="$(adb shell cat /sdcard/ui.xml 2>/dev/null | grep -oE '(text|content-desc)="[^"]+"' | sed 's/^[a-z-]*="//; s/"$//' | tr '\n' ' ')"
    echo "$seen $res" | grep -Eqi "$wantscreen" || ok=0
  fi
  if echo "$res" | grep -Eqi "^(Error:|\(no result|Question:|I'm not sure|I didn't|I couldn't|Couldn't|.* is busy|.*didn't accept)"; then ok=0; fi
  if [ $ok = 1 ]; then pass=$((pass+1)); mark=PASS; else fail=$((fail+1)); mark=FAIL; fi
  ms=$(echo "$res" | grep -oE '\([0-9]+ ms\)$' | tr -dc 0-9)
  short="$(echo "$res" | sed -E 's/  \([0-9]+ ms\)$//')"
  # What Vajra heard (voice tests), shown before the result.
  heardline="$(echo "$seg" | grep -E '^Command: ' | head -1 | sed 's/^Command: //; s/   (heard: .*//')"
  if [ "$cat_" = "voice" ] || [ "$cat_" = "guess" ]; then short="heard \"$heardline\" → $short"; fi
  echo "| $n | $cat_ | $cmd | ${short//|//} | ${ms:-} | $path${first:+ (1st ${first})} | $pkg | $mark |" >> "$REPORT"
  echo "$cat_,\"$cmd\",$ok,${ms:-},${first:-},$path,$pkg,\"${short//\"/}\"" >> "$CSV"
  echo "[$mark] ($cat_) $cmd -> $short  [$pkg, ${ms:-?} ms, $path]"
done 3< e2e/scenarios.txt

echo "" >> "$REPORT"; echo "**$pass passed, $fail failed of $n**" >> "$REPORT"
python3 e2e/summary.py "$CSV" >> "$REPORT" || true
dump > "$OUT/vajra-log.txt"; adb shell cat /sdcard/Android/data/$PKG/files/vajra-log-timed.txt > "$OUT/vajra-log-timed.txt" 2>/dev/null
adb logcat -d -v time > "$OUT/logcat.txt" 2>/dev/null
grep -E "AndroidRuntime|FATAL" "$OUT/logcat.txt" | head -200 > "$OUT/crashes.txt"
adb shell pm list packages > "$OUT/packages.txt"
cat "$REPORT"
