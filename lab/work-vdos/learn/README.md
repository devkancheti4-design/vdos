# Does Model L + the All Net learn? (vdos test 1)

The owner's own command stream: the shell history on this laptop (`~/.zsh_history`, 1,893 lines, no time stamps), split into
1,252 steps (compound lines split at `&&`, `||`, `;`; 17 lines were not commands). 240 different commands; 19.2% of the steps were a
command never seen before, which no learner can name. Only command names (with the subcommand for tools such as git, npm, launchctl)
and each line's shape are used. No name is printed or saved: the logs and JSON hold numbers only.

Every step, before it is taught, each learner says what the owner runs next, from the system strand (law module 12): 8 genes of 8
numbers (the last 4 commands, the last pair and three, the mix of the last 12, the last line's shape). Then the teacher (what the
owner really ran) teaches every learner the same label. So every score is on a step the learner had not been taught.

- **Engine:** the eyes app's `Eyes` class, unchanged: per command 8 gene All Nets, a reader of Model L's knowledge (8 looks, 1,920
  numbers each) and a judge All Net; every lesson rehearses 24 kept ones.
- **Plain reader:** the same NLMS reader on the same 64 numbers with no Model L, same lessons and rehearsals.
- **Counting:** the most frequent command; the bigram (most frequent follower of the last command); the trigram; each backs off.
- **Training wheels:** a command offered right 10 times in a row graduates and would run by itself; a wrong run sends it back.
- **Forgetting:** the first 30% (375 steps) asked again with no lessons, right after learning them and at the end.

```
bash run.sh                      # perfect teacher, 24 rehearsals -> out/clean.json
bash run.sh ~/.zsh_history 24 0.1 noisy10   # the teacher wrong 10% of the time
```

## Results (1 Dec 2026, one M4 Pro, 169 s a run)

Guessing the next command before being told (all 1,252 steps; in brackets, only steps whose command had been seen before):

| learner | top-1 | top-3 | teacher wrong 10%: top-1 / top-3 |
|---|---|---|---|
| Engine (judges' final call) | 32.7% (40.4) | 37.9% (46.9) | 28.5 / 34.3 |
| **Gene All Nets alone** | **36.7% (45.5)** | **54.7% (67.7)** | **32.3 / 52.2** |
| Model L reader alone | 35.1% (43.5) | 51.2% (63.3) | 31.3 / 46.8 |
| Plain reader, no Model L | 34.2% (42.3) | 50.6% (62.5) | 31.3 / 47.2 |
| Counting: trigram | 34.2% (42.3) | 51.0% (63.0) | 32.7 / 49.9 |
| Counting: bigram | 31.5% (39.0) | 48.8% (60.4) | 30.8 / 47.6 |
| Counting: most frequent | 18.2% | 27.1% | 17.6 / 26.8 |

Forgetting, the first 375 steps asked again (top-1, just learned -> at the end):

| learner | perfect teacher | teacher wrong 10% |
|---|---|---|
| Gene All Nets | 69.9% -> 82.4% | 58.1% -> 77.1% |
| Model L reader | 41.1% -> 42.7% | 44.0% -> 40.0% |
| Plain reader, no Model L | 39.2% -> 17.1% | 34.1% -> 13.3% |
| Engine | 37.9% -> 34.1% | 39.7% -> 36.5% |
| Trigram (counts) | 72.3% -> 70.7% | 66.9% -> 65.3% |

With 1 rehearsal (no replay of kept lessons, `out/smoke.json`), the readers guessed about as well online (Model L reader 36.3%,
plain 37.1%) but forgot almost everything (first 375 steps at the end: Model L reader 1.6%, plain 2.1%, gene All Nets 5.3%).

Training wheels: the engine would have run a command by itself on 2.1% of steps (right 76.9% of those), the bigram 2.4% (90.0%).
Ten right in a row almost never happens here, because the next command is genuinely open.

Time: Model L's 8 looks 10.9 ms a step (all cores); an answer from every learner 3.0 ms; a lesson with 24 rehearsals 119 ms (one core).

## What it shows

- They learn as they go: the gene All Nets guess the owner's next command better than counting (36.7% vs the trigram's 34.2% first
  guess, 54.7% vs 51.0% within three), and keep the lead with a teacher who is wrong 10% of the time (52.2% vs 49.9% within three).
- They do not forget: old habits got sharper in the gene All Nets (69.9% -> 82.4%) and held in Model L's reader (41.1% -> 42.7%), while
  the same reader without Model L lost more than half (39.2% -> 17.1%). Rehearsal is needed (1 rehearsal forgets everything).
- The judge (built for photos) did worse than its own parts (32.7% vs 36.7%): commands need their own way of combining the parts.
- Graduation by 10 right in a row fits fixed jobs (these words -> this command), not guessing an open next step: there, offer the top 3.
- One person, 1,252 steps: the lead over counting is a few points (top-1 +2.5, top-3 +3.7). The 50-user public set would settle it.
