# Offline checks (no phone, seconds)

Needs a JDK, kotlinc 2.3 and the org.json jar. From the repo root:

```
A=android/app/src/main/java/com/vajra/agent
FILES=$(grep -L "^import android\|^import androidx\|^import com.google" $A/*.kt | grep -v -e AppMap.kt -e Explorer.kt -e Reactive.kt -e LlmClient.kt -e Stt.kt -e Venus.kt -e Ws.kt)
kotlinc -cp json.jar $FILES e2e/tools/Stubs.kt e2e/tools/Explore.kt -d /tmp/ex.jar
CP=/tmp/ex.jar:json.jar:$KOTLIN_HOME/lib/kotlin-stdlib.jar
python3 e2e/check_rules.py $CP        # the 1,000 emulator scenarios
python3 e2e/score_phrasings.py $CP    # the 4,500 everyday phrasings (e2e/phrasings.tsv)
```
