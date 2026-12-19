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
# Messages is the default SMS app on a real phone (sent texts are then saved where the test can check them).
adb shell cmd role add-role-holder android.app.role.SMS com.google.android.apps.messaging 0 >/dev/null 2>&1
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.VajraService
adb shell settings put secure accessibility_enabled 1
sleep 4
# The disclosure: a person reads it and says "I agree"; the test does that step (Vajra refuses to act until then).
adb shell am broadcast $RX -a $PKG.TEST_CONFIG --ez agree true >/dev/null
sleep 1
adb shell am broadcast $RX -a $PKG.TEST_DUMP >/dev/null; sleep 0.5
adb shell cat /sdcard/Android/data/$PKG/files/vajra-log.txt 2>/dev/null | grep -i "test config" | tail -1

# The app screen (glass design): top, middle, bottom.
adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 5
shot app-1-top
adb shell input swipe 540 1800 540 500 400; sleep 2; shot app-2
adb shell input swipe 540 1800 540 500 400; sleep 2; shot app-3
adb shell input swipe 540 1800 540 500 400; sleep 2; shot app-4
adb shell input swipe 540 1800 540 500 400; sleep 2; shot app-5-bottom

# Brains: Gemini (your test key) plus the same key through the "other server" slot, so swarm has two AIs.
# AI=openrouter (workflow input) tests OpenRouter alone with its default models (Inkling 2 Mini, backup Gemini 2.5 Flash).
# AI=claude tests Claude alone (Haiku 5.5 for normal steps, Sonnet 5.5 when stuck); needs the repo secret VAJRA_TEST_CLAUDE_KEY.
if [ "${AI:-gemini}" = "claude" ]; then
  if [ -z "${CLAUDE_KEY:-}" ]; then echo "AI=claude but the repo secret VAJRA_TEST_CLAUDE_KEY is not set"; exit 1; fi
  adb shell am broadcast $RX -a $PKG.TEST_CONFIG --es provider claude --es key "$CLAUDE_KEY" --es mode server_only --es members claude >/dev/null
  echo "AI under test: Claude"
elif [ "${AI:-gemini}" = "openrouter" ] && [ -n "${OPENROUTER_KEY:-}" ]; then
  adb shell am broadcast $RX -a $PKG.TEST_CONFIG --es provider openrouter --es key "$OPENROUTER_KEY" --es mode server_only --es members openrouter >/dev/null
  echo "AI under test: OpenRouter"
elif [ -n "${GEMINI_KEY:-}" ]; then
  members=gemini,custom
  # With the OpenRouter test key too, it is switched on as the relay's backup: when Gemini's free allowance runs out, it takes over.
  if [ -n "${OPENROUTER_KEY:-}" ]; then
    adb shell am broadcast $RX -a $PKG.TEST_CONFIG --es provider openrouter --es key "$OPENROUTER_KEY" >/dev/null
    members=gemini,custom,openrouter; echo "OpenRouter switched on as the backup"
  fi
  adb shell am broadcast $RX -a $PKG.TEST_CONFIG --es provider custom --es baseurl https://generativelanguage.googleapis.com/v1beta/openai --es key "$GEMINI_KEY" --es model gemini-flash-lite-latest >/dev/null
  adb shell am broadcast $RX -a $PKG.TEST_CONFIG --es provider gemini --es key "$GEMINI_KEY" --es mode server_only --es members $members >/dev/null
fi
sleep 1
adb shell input keyevent KEYCODE_HOME; sleep 1
adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 4; shot app-6-configured

# Video of each agent task (adb screenrecord); if this emulator can't record, a picture every 3 s instead.
mkdir -p "$OUT/videos"
adb shell screenrecord --time-limit 2 /sdcard/probe.mp4 >/dev/null 2>&1
CANREC=$(adb shell stat -c %s /sdcard/probe.mp4 2>/dev/null | tr -dc 0-9); [ "${CANREC:-0}" -gt 1000 ] && CANREC=1 || CANREC=0
echo "screen recording works: $CANREC"
rec_start() {
  if [ "$CANREC" = 1 ]; then adb shell screenrecord --bit-rate 900000 --size 540x1200 --time-limit 175 /sdcard/rec.mp4 >/dev/null 2>&1 & RECPID=$!
  else ( i=0; while :; do adb exec-out screencap -p > "$OUT/videos/$1-$(printf %03d $i).png" 2>/dev/null; i=$((i+1)); sleep 3; done ) & RECPID=$!; fi
}
rec_stop() {
  if [ "$CANREC" = 1 ]; then adb shell pkill -INT screenrecord >/dev/null 2>&1; sleep 1.5; wait $RECPID 2>/dev/null; adb pull /sdcard/rec.mp4 "$OUT/videos/$1.mp4" >/dev/null 2>&1; adb shell rm -f /sdcard/rec.mp4
  else kill $RECPID 2>/dev/null; wait $RECPID 2>/dev/null; fi
}
# ONLY (workflow input): run just the categories matching this regex, to keep a run short.
ONLY="${ONLY:-.*}"
# SCEN: which list (e2e/scenarios-1000.txt for the big run). SHARD/SHARDS: this emulator runs every SHARDS-th scenario.
SCEN="${SCEN:-e2e/scenarios.txt}"; SHARD="${SHARD:-0}"; SHARDS="${SHARDS:-1}"
BIG=0; [ "$SCEN" != "e2e/scenarios.txt" ] && BIG=1
idx=-1
# Big run: every scenario starts from the same phone (settings back to normal, apps closed, empty log).
reset_state() {
  adb shell "cmd uimode night no; svc wifi enable; cmd bluetooth_manager disable; cmd notification set_dnd off; settings put global zen_mode 0;
    settings put system screen_off_timeout 30000; settings put system font_scale 1.0; settings put system accelerometer_rotation 0;
    settings put global low_power 0; settings put system screen_brightness_mode 0; settings put system screen_brightness 128;
    for p in com.android.chrome com.google.android.youtube com.google.android.apps.maps com.google.android.deskclock com.google.android.apps.messaging com.google.android.contacts com.android.settings com.google.android.calendar com.google.android.dialer com.google.android.documentsui com.google.android.apps.photos com.android.vending com.android.camera; do am force-stop \$p; done;
    input keyevent KEYCODE_HOME" >/dev/null 2>&1
  adb shell am broadcast $RX -a $PKG.TEST_CLEAR >/dev/null
}

# EXPLORE (shard 0 of the big run): the exploration robot maps these apps first, so the scenarios can use the map.
if [ -n "${EXPLORE:-}" ] && [ "$SHARD" = 0 ]; then
  adb shell am broadcast $RX -a $PKG.TEST_EXPLORE --es apps "\"$EXPLORE\"" >/dev/null; e0=$(date +%s)
  until dump | grep -q '^Explorer: finished' || [ $(( $(date +%s) - e0 )) -gt 1500 ]; do sleep 10; done
  dump | grep '^Explorer:' | tee "$OUT/explorer.txt"
  adb shell am broadcast $RX -a $PKG.TEST_STOP >/dev/null; adb shell input keyevent KEYCODE_HOME
fi

REPORT="$OUT/report.md"; CSV="$OUT/results.csv"
echo "category,command,ok,ms,first_step_ms,path,screen,result" > "$CSV"
echo "| # | Category | Command | Result | ms | Path | Screen | Check |" > "$REPORT"
echo "|---|---|---|---|---|---|---|---|" >> "$REPORT"
n=0; pass=0; fail=0
# (fd 3, because adb would otherwise swallow the rest of the list from stdin)
while IFS= read -r line <&3; do
  [[ -z "$line" || "$line" == \#* ]] && continue
  if [[ "$line" == "@home" ]]; then adb shell input keyevent KEYCODE_HOME; sleep 1.5; continue; fi
  if [[ "$line" == @out* ]]; then
    echo "relay" | grep -Eq "^(${ONLY})$" || continue
    adb shell am broadcast $RX -a $PKG.TEST_CONFIG --es out "${line#@out }" >/dev/null; echo "(${line#@out } marked as used up for today)"; continue
  fi
  if [[ "$line" == @stoptest* ]]; then
    echo "stop" | grep -Eq "^(${ONLY})$" || continue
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
  wantstate="$(echo "$line" | awk -F' ;; ' '{print $6}' | sed 's/^ *//; s/ *$//')"
  setup="$(echo "$line" | awk -F' ;; ' '{print $7}' | sed 's/^ *//; s/ *$//')"
  echo "$cat_" | grep -Eq "^(${ONLY})$" || continue
  adb get-state >/dev/null 2>&1 || { echo "EMULATOR LOST: stopping this shard"; echo "emulator lost after $n scenarios" > "$OUT/LOST.txt"; break; }
  idx=$((idx+1)); [ $((idx % SHARDS)) -eq "$SHARD" ] || continue
  limit=60; [ "$cat_" = "new" ] || [ "$cat_" = "relay" ] && limit=120; [ "$cat_" = "long" ] && limit=180
  case "$cat_" in two) limit=120;; three|agent) limit=150;; four) limit=180;; esac
  if [ $BIG = 1 ]; then reset_state; sleep 1; [ -n "$setup" ] && [ "$setup" != "-" ] && { adb shell "$setup" >/dev/null 2>&1; sleep 4; }; fi
  n=$((n+1))
  vname=$(printf "%02d" $n)-$(echo "$cmd" | tr -cs 'a-zA-Z0-9' '-' | cut -c1-40)
  [ "$cat_" = "new" ] || [ "$cat_" = "fix" ] && rec_start "$vname"
  before=$(results)
  asked=$(dump | grep -c "^Asked: ")
  linesBefore=$(dump | wc -l)
  t0=$(date +%s)
  adb shell am broadcast $RX -a $PKG.TEST_COMMAND --es cmd "\"$cmd\"" >/dev/null
  while [ "$(results)" -le "$before" ] && [ $(( $(date +%s) - t0 )) -lt $limit ]; do
    sleep 0.7
    # Vajra asked something out loud ("Add gym on Tue 8:15 PM to your calendar?"): answer "yes" like a person.
    # Payments ("say approve") are never answered by the test.
    q=$(dump | grep -c '^Asked: ')
    if [ "$q" -gt "$asked" ]; then
      asked=$q
      dump | grep '^Asked: ' | tail -1 | grep -qi 'approve' || { sleep 1; adb shell am broadcast $RX -a $PKG.TEST_ANSWER --es said yes >/dev/null; }
    fi
  done
  sleep 1.2
  if [ "$(results)" -le "$before" ]; then
    res="(no result in $limit s)"
    adb shell am broadcast $RX -a $PKG.TEST_STOP >/dev/null; s0=$(date +%s)
    while [ "$(results)" -le "$before" ] && [ $(( $(date +%s) - s0 )) -lt 60 ]; do sleep 1; done
    res="$res; stopped after $(( $(date +%s) - s0 )) s"
  else
    res="$(dump | grep '^Result: ' | tail -1 | sed 's/^Result: //')"
  fi
  [ "$cat_" = "new" ] || [ "$cat_" = "fix" ] && rec_stop "$vname"
  # This command's own log lines: from its "Command:" line to its "Result:" line.
  seg="$(dump | tail -n +$((linesBefore+1)))"
  path=instant
  echo "$seg" | grep -q '^Planner \[' && path=ai-plan
  echo "$seg" | grep -qE '^Step [0-9]+ \[(server|phone)' && path=ai-steps
  echo "$seg" | grep -q '^Answer \[' && path=ai-answer
  echo "$seg" | grep -q '^Agent turn' && path="agent ($(echo "$seg" | grep -c '^Agent turn') turns)"
  first="$(echo "$seg" | grep -oE 'first (step|command) after [0-9]+ ms' | head -1 | tr -dc 0-9)"
  echo "$seg" > "$OUT/videos/$vname.log.txt"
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
  # The phone's real settings afterwards (e.g. "settings get global bluetooth_on => ^1"); a check the emulator refuses is skipped.
  why=""
  if [ -n "$wantstate" ] && [ "$wantstate" != "-" ]; then
    while IFS= read -r chk; do
      c="${chk%% => *}"; want="${chk#* => }"
      got="$(adb shell "$c" </dev/null 2>&1 | tr -d '\r' | head -c 400)"
      echo "$got" | grep -Eqi "Permission Denial|SecurityException|Unknown command|not found|Error while" && continue
      echo "$got" | grep -Pqi -- "$want" || { ok=0; why="$why [state: $c gave '$(echo "$got" | head -c 40)']"; }
    done < <(echo "$wantstate" | sed 's/ && /\n/g')
  fi
  if echo "$res" | grep -Eqi "^(Error:|\(no result|Question:|I'm not sure|I didn't|I couldn't|Couldn't|.* is busy|.*didn't accept)"; then ok=0; fi
  # Not Vajra's fault: the free AI allowance ran out (counted separately in the summary).
  lim=0; echo "$res" | grep -Eqi "used (up|today)|allowance|quota|rate.?limit|429|every connected AI is busy|No AI" && lim=1
  if [ $ok = 1 ]; then pass=$((pass+1)); mark=PASS; else fail=$((fail+1)); mark=FAIL; [ $lim = 1 ] && mark="FAIL (AI limit)"; fi
  [ $BIG = 1 ] && [ $ok = 1 ] && rm -f "$OUT/$name.png" "$OUT/videos/$vname.log.txt"
  [ -n "$why" ] && res="$res$why"
  ms=$(echo "$res" | grep -oE '\([0-9]+ ms\)$' | tr -dc 0-9)
  short="$(echo "$res" | sed -E 's/  \([0-9]+ ms\)$//')"
  # What Vajra heard (voice tests), shown before the result.
  heardline="$(echo "$seg" | grep -E '^Command: ' | head -1 | sed 's/^Command: //; s/   (heard: .*//')"
  if [ "$cat_" = "voice" ] || [ "$cat_" = "guess" ]; then short="heard \"$heardline\" → $short"; fi
  echo "| $n | $cat_ | $cmd | ${short//|//} | ${ms:-} | $path${first:+ (1st ${first})} | $pkg | $mark |" >> "$REPORT"
  echo "$cat_,\"$cmd\",$ok,${ms:-},${first:-},$path,$pkg,\"${short//\"/}\"" >> "$CSV"
  echo "[$mark] ($cat_) $cmd -> $short  [$pkg, ${ms:-?} ms, $path]"
done 3< "$SCEN"

echo "" >> "$REPORT"; echo "**$pass passed, $fail failed of $n**" >> "$REPORT"
python3 e2e/summary.py "$CSV" >> "$REPORT" || true
dump > "$OUT/vajra-log.txt"; adb shell cat /sdcard/Android/data/$PKG/files/vajra-log-timed.txt > "$OUT/vajra-log-timed.txt" 2>/dev/null
# What Vajra learned in this run (paths by name, with blanks for names/messages) for the shared library.
mkdir -p "$OUT/learned"
for f in paths.json path_stats.json appmap.tsv; do adb shell cat /sdcard/Android/data/$PKG/files/$f > "$OUT/learned/$f" 2>/dev/null || true; done
adb logcat -d -v time > "$OUT/logcat.txt" 2>/dev/null
grep -E "AndroidRuntime|FATAL" "$OUT/logcat.txt" | head -200 > "$OUT/crashes.txt"
adb shell pm list packages > "$OUT/packages.txt"
cat "$REPORT"
