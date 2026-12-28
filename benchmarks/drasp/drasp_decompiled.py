#!/usr/bin/env python3
"""Check the D-RASP programs that Huang et al. decompiled from trained transformers.

    python3 benchmarks/drasp/drasp_decompiled.py --macros paper/drasp-decompiled.tex --table paper/drasp-decompiled-table.tex
    python3 benchmarks/drasp/drasp_decompiled.py --summarize-only --macros paper/drasp-decompiled.tex \
        --table paper/drasp-decompiled-table.tex

The programs are benchmarks/drasp/decompiled/*.json (see the README there), each compared with
the reference program of its language in benchmarks/literature/programs/crasp/. For each
program D with reference R, this runs

    ./raspv drasp compare D R --check-length 12 --max-words 100000 --random-words 200 --max-length 150
    ./raspv drasp translate D --to crasp --out B.crasp        (exact arithmetic)
    ./raspv crasp verify equivalent R B.crasp --timeout 600     (if D agrees with R and B exists)
    ./raspv drasp eval D ""                                     (the empty word, which C-RASP rejects)
    ./raspv drasp eval D W                                      (each long word W, given as runs)

and records the verdicts, the shortest disagreement, the size of B and the seconds of each
step. One JSON line per program goes to --out, which this replaces. The summary is printed;
--macros writes it as LaTeX macros for the paper, together with the numbers of
decompiled_robustness.py and decompiled_transformer.py (their --out files), and --table writes
the rows of the paper's table of the decompiled programs.
"""
import argparse
import json
import math
import re
import subprocess
import sys
import tempfile
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import drasp_check as dc  # noqa: E402

ROOT = dc.ROOT
RASPV = str(ROOT / 'raspv')
DIR = 'benchmarks/drasp/decompiled'
REFS = 'benchmarks/literature/programs/crasp'
RESULTS = ROOT / 'benchmarks/drasp/results'
OUT = RESULTS / 'decompiled-20261228.jsonl'
ROBUSTNESS = RESULTS / 'decompiled-robustness-20261228.json'
TRANSFORMER = RESULTS / 'decompiled-transformer-20261228.json'
TIMEOUT = 600
# Program, its language over RASPV's letters (Tomita: a = 0, b = 1), and long words given as runs,
# each with whether it belongs to the language.
PROGRAMS = [
    ('tomita-2', r'(ba)*', []),
    ('abcde-plus', r'a+b+c+d+e+', []),
    ('abd-bc', r'[ab]*d[bc]*', [('a^27355115 d a', False), ('a^27355116 d a', False), ('a^29900000 d c', True)]),
    ('tomita-7', r'a*b*a*b*', []),
]
# The language of each program as the paper's table names it.
DISPLAY = {'tomita-2': r'Tomita~2', 'abcde-plus': r'$a^+b^+c^+d^+e^+$', 'abd-bc': r'$\{a,b\}^*d\{b,c\}^*$',
           'tomita-7': r'Tomita~7'}
# The nine formal languages for which Huang et al. decompiled a program (their Appendix K), by RASPV's
# names, and why the four that are not checked here are left out.
HUANG_PROGRAMS = {'tomita-1': 'constant', 'tomita-2': 'checked', 'abcde-plus': 'checked', 'abd-bc': 'checked',
                  'tomita-7': 'checked', 'dyck1-depth-2': 'feed-forward', 'dyck1-depth-4': 'feed-forward',
                  'dyck1-depth-12': 'positions', 'aa-star': 'positions'}


def run(cmd, timeout):
    start = time.monotonic()
    try:
        r = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return None, round(time.monotonic() - start, 2)
    return r, round(time.monotonic() - start, 2)


def last(r):
    lines = r.stdout.strip().splitlines() if r is not None else []
    return lines[-1] if lines else None


def check(name, language, long_words):
    program, ref = f'{DIR}/{name}.json', f'{REFS}/{name}.crasp'
    rec = {'program': program, 'reference': ref, 'language': language, 'timeout': TIMEOUT}
    r, rec['compare_seconds'] = run([RASPV, 'drasp', 'compare', program, ref, '--check-length', '12', '--max-words',
                                     '100000', '--random-words', '200', '--max-length', '150', '--seed', '1'], 3600)
    text = (r.stderr + r.stdout) if r is not None else ''
    verdicts = re.findall(r'^(AGREES|DISAGREES)$', text, re.M)  # drasp compare reports on stderr
    rec['compare'] = verdicts[-1] if verdicts else 'ERROR'
    m = re.search(r'all (\d+) nonempty words up to length (\d+) and (\d+) random words up to length (\d+)', text)
    if m:
        rec['short_words'], rec['check_length'], rec['random_words'], rec['max_length'] = map(int, m.groups())
    m = re.search(r'disagreement on (\S+) \(length (\d+)\)', text)
    if m:
        rec['disagreement'], rec['disagreement_length'] = m[1], int(m[2])
    with tempfile.TemporaryDirectory() as tmp:
        back = Path(tmp, 'back.crasp')
        r, rec['translate_seconds'] = run([RASPV, 'drasp', 'translate', program, '--to', 'crasp', '--out', str(back)],
                                          600)
        m = r is not None and re.search(r'C-RASP: (\d+) Boolean and (\d+) count rules', r.stderr)
        if m and back.exists():
            rec['translation'] = 'C-RASP'
            rec['back_boolean'], rec['back_count'] = int(m[1]), int(m[2])
        else:
            m = r is not None and re.search(r'UNSUPPORTED: (.*)', r.stderr + r.stdout)
            rec['translation'] = 'UNSUPPORTED' if m else 'ERROR'
            if m:
                rec['unsupported'] = m[1].strip()
        if rec['translation'] == 'C-RASP' and rec['compare'] == 'AGREES':
            r, rec['verify_seconds'] = run([RASPV, 'crasp', 'verify', 'equivalent', ref, str(back), '--timeout',
                                            str(TIMEOUT)], TIMEOUT + 600)
            v = last(r)
            rec['verify'] = v if v in ('PROVED', 'REFUTED', 'UNKNOWN') else 'ERROR'
            if r is not None:
                rec['verify_tail'] = (r.stderr.strip().splitlines() + r.stdout.strip().splitlines())[-4:]
    r, _ = run([RASPV, 'drasp', 'eval', program, ''], 600)
    rec['accepts_empty'] = {'true': True, 'false': False}.get(last(r))
    rec['empty_in_language'] = re.fullmatch(language, '') is not None
    rec['long_words'] = []
    for word, member in long_words:
        r, seconds = run([RASPV, 'drasp', 'eval', program, word], 600)
        rec['long_words'].append({'word': word, 'in_language': member, 'seconds': seconds,
                                  'accepted': {'true': True, 'false': False}.get(last(r))})
    return rec


def tomita(word):
    """A word of RASPV's Tomita letters in the paper's letters 0 and 1."""
    return word.translate(str.maketrans('ab', '01'))


def runs_m(word):
    """The exponent of the first run of a word given as runs, such as 27355116 in a^27355116 d a."""
    return int(re.match(r'\w\^(\d+)', word)[1])


def aggregates(program):
    return sum('aggregate' in op for op in json.loads((ROOT / program).read_text())['ops'])


def wrong_long_words(r):
    return [w for w in r['long_words'] if w['accepted'] != w['in_language']]


def table(records):
    """The rows of the paper's table: language, aggregates, rules of the translation back, the length up to
    which the program agrees with the reference on every word, and the result for all lengths."""
    rows = [r'\begin{tabular}{@{}lcccl@{}}\toprule', r'Language & Aggregates & Rules & Agrees up to & Result\\\midrule']
    for r in records:
        name = Path(r['program']).stem
        rules = r['back_boolean'] + r['back_count'] if r['translation'] == 'C-RASP' else '--'
        agrees = r['check_length'] if r['compare'] == 'AGREES' else r['disagreement_length'] - 1
        if r['compare'] == 'DISAGREES':
            word = tomita(r['disagreement']) if name.startswith('tomita') else r['disagreement']
            result = (f"{'rejects' if re.fullmatch(r['language'], r['disagreement']) else 'accepts'} ${word}$")
        elif wrong_long_words(r):
            w = min(wrong_long_words(r), key=lambda w: runs_m(w['word']))
            letters = w['word'].split()
            result = (f"{'accepts' if w['accepted'] else 'rejects'} "
                      f"$a^{{{dc.number(runs_m(w['word']))}}}{''.join(letters[1:])}$; Kind2 {r['verify']}")
        else:
            result = f"Kind2 {r['verify']} ({r['verify_seconds']:.0f}\\,s)"
        rows.append(f"{DISPLAY[name]} & {aggregates(r['program'])} & {rules} & {agrees} & {result}\\\\")
    rows[-1] += r'\bottomrule'
    return '\n'.join(rows + [r'\end{tabular}']) + '\n'


def summarize(records, macros=None, table_out=None):
    by = {Path(r['program']).stem: r for r in records}
    for r in records:
        parts = [f"compare {r['compare']}"]
        if 'disagreement' in r:
            parts.append(f"shortest disagreement {r['disagreement']}")
        parts.append(f"translation {r['translation']}" + (f" ({r['unsupported']})" if 'unsupported' in r else ''))
        if 'verify' in r:
            parts.append(f"Kind2 {r['verify']} in {r['verify_seconds']} s")
        for w in r['long_words']:
            parts.append(f"{w['word']}: accepted {w['accepted']} (in the language: {w['in_language']})")
        print(f"{Path(r['program']).stem}: " + '; '.join(parts))
    if table_out:
        Path(table_out).write_text('% Generated by benchmarks/drasp/drasp_decompiled.py; do not edit.\n' + table(records))
        print(f'wrote {table_out}')
    if not macros:
        return
    out = [r'% Generated by benchmarks/drasp/drasp_decompiled.py; do not edit.']

    def macro(key, value):
        out.append(f'\\newcommand{{\\Decomp{key}}}{{{value}}}')
    ab = by['abd-bc']
    macro('AbdBcWords', dc.number(ab['short_words']))
    macro('AbdBcLength', ab['check_length'])
    macro('Timeout', TIMEOUT)
    wrong = wrong_long_words(ab)
    macro('AbdBcAccepted', dc.number(min(runs_m(w['word']) for w in wrong if w['accepted'])))
    macro('AbdBcRejected', dc.number(min(runs_m(w['word']) for w in wrong if not w['accepted'])))
    macro('TomitaSevenWord', tomita(by['tomita-7']['disagreement']))
    if ROBUSTNESS.exists():
        rb = json.loads(ROBUSTNESS.read_text())
        t7, abr = rb['tomita-7'], rb['abd-bc']
        macro('RobustReadings', dc.number(t7['readings']))
        # Rounded outwards, so that the printed interval contains the computed one.
        macro('RobustLogitLow', f"{math.floor(t7['interval_logit'][0] * 1000) / 1000:.3f}")
        macro('RobustLogitHigh', f"{math.ceil(t7['interval_logit'][1] * 1000) / 1000:.3f}")
        macro('RobustLimit', abr['limit_logit_c_after_a^m_d'])
        macro('RobustLow', dc.number(abr['first_wrong_min']))
        macro('RobustHigh', dc.number(abr['first_wrong_max']))
    if TRANSFORMER.exists():
        tr = json.loads(TRANSFORMER.read_text())
        macro('TransformerWords', dc.number(tr['words']))
        positions = set(tr['n_positions_by_program'].values())
        if len(positions) == 1:
            macro('Positions', positions.pop())
    Path(macros).write_text('\n'.join(out) + '\n')
    print(f'wrote {macros}')


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n\n')[0])
    ap.add_argument('--out', type=Path, default=OUT)
    ap.add_argument('--summarize-only', action='store_true')
    ap.add_argument('--macros', help='write LaTeX macros here')
    ap.add_argument('--table', help="write the rows of the paper's table here")
    a = ap.parse_args()
    if not a.summarize_only:
        subprocess.run([RASPV, 'build'], cwd=ROOT, capture_output=True)
        records = []
        for name, language, long_words in PROGRAMS:
            print(f'checking {name}', file=sys.stderr)
            records.append(check(name, language, long_words))
        a.out.parent.mkdir(parents=True, exist_ok=True)
        a.out.write_text(''.join(json.dumps(r) + '\n' for r in records))
    records = dc.load(a.out)
    summarize(records, a.macros, a.table)
    errors = [r['program'] for r in records if 'ERROR' in (r['compare'], r['translation'], r.get('verify'))]
    if errors:
        print('errors:', errors, file=sys.stderr)
    return 1 if errors else 0


if __name__ == '__main__':
    sys.exit(main())
