# Supplemental experiments

The primary comparison (125 + 50 runs) and the 18 Java controls are separate from these 524 JVM invocations. The sum is 717. Each series has a design.json with run order and a runs.csv in that order. Match cases by block and position, since multiple conditions use the same custom scenario label. Keep blocks separate across series.

From benchmark/ in the unpacked reproduction archive, with Python 3 and assertions enabled, run

~~~sh
python3 -B ../output/panel/check.py
~~~

The command checks supplemental identities, recorded parameters, available script and source digests, consistency of traced percentiles and derived CSVs. It also validates the earlier controls and regenerates the original tables for a byte comparison. Check SHA256SUMS at the archive root for file integrity. The archived manifests identify the measured binaries by hash. They do not certify a clean source checkout.

## New measurements

Use a Git checkout, JDK 21 in JAVA_HOME and the Gradle wrapper. Build with ./gradlew :runner:installDist from benchmark/. Scala diagnostics compile temporary classes against the distribution and the Gradle module cache under GRADLE_USER_HOME (defaults to ~/.gradle). They look for Scala 3 compiler, interfaces and tasty-core 3.3.5, scala-asm 9.7.0-scala-2, compiler-interface 1.9.6 and util-interface 1.9.8. Use fresh output directories. Run one series at a time.

~~~sh
p=../output/panel
python3 -B $p/sweep.py new-sensitivity
python3 -B $p/adapters.py new-adapters
python3 -B $p/window.py new-window
python3 -B $p/scala_tail.py new-tail
python3 -B $p/callback.py new-callback
python3 -B $p/callback.py new-staged --staged
python3 -B $p/cases.py new-cases
python3 -B $p/deadline.py new-deadline
~~~

For existing data use the corresponding directory under $p and append --verify. cases.py and deadline.py print the two matching summary files in verification mode. summary.py combines the three Scala trace series in the adjacent directories. Original launcher versions in recorded/ preserve manifest hashes. After capture, verification of the Scala command line was corrected for the JVM argument offset and a staged option was added. The summaries use the saved observations. The excluded Java window pilot is outside the release. Earlier rehearsal notes describe the pre-extension defence.

## Reading the results

The sweep and adapter series test peak occupancy. The window series counts Java completions in [1,11) seconds. The Scala series compare the original chain, a traced chain and a fused task, then vary only final callback placement within each traced shape. The 13 matched settings span client, pool and permit limits, waiting paths, CPU work, delay, fan-out and budgets. The deadline audit scores the same parents twice, counting all successes and then only successes below 23 ms. A late success is distinct from a timeout. No series timestamps every child release.
