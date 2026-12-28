#!/usr/bin/env python3
"""Translate every B-RASP and C-RASP program of the artifact into D-RASP and check it.

    python3 benchmarks/drasp/drasp_check.py -j 8                  # check, then summarize
    python3 benchmarks/drasp/drasp_check.py --summarize-only      # summarize recorded results

For every distinct program (by content; the first path in sorted order represents
its copies) under benchmarks/, brasp/examples/ and crasp/examples/ (in a git
checkout, only the files that git does not ignore, so that old local results do
not count), this runs

    ./raspv brasp|crasp translate PROGRAM --to drasp --json --precision P

with P = 1 for B-RASP and P = 0 for C-RASP. That command compares the D-RASP
interpreter, in exact arithmetic and at precision P, with RASPV's own evaluator on
every word up to length 8 (up to the largest length with at most 100,000 words,
if there are more) and on 50 random words up to length 300 (Proposition prop:drasp-crasp needs no more than p = 0 and
prop:drasp-brasp no more than p = 1). It prints AGREES, DISAGREES or UNSUPPORTED
(a C-RASP program that recurses through #<, or a code too large to build). If
the full check takes longer than --timeout seconds, the shorter check below
follows (the record says so in full_check); if a shorter check takes that long
too, the record keeps the sizes of the translation and has the verdict TIMEOUT.
Records also keep the time limit and the seconds that the check took.
Programs larger than --large bytes (the biggest parameterized verification
instances, of nesting depth up to 64,000) get a shorter check: every word up to
the largest length, at most 4, with at most 30 words, and 3 random words up to
length 12. Large programs with 30 or more letters, for which these words would be
the empty word alone, get the full check. C-RASP files without an Out rule
(inputs of other tools) are skipped. Placeholder files, which stand in for a
missing program and say so in a comment that starts with STUB (such as
crasp/examples/tomita-3.crasp, whose alphabet the C-RASP learner needs), are not
programs: they are neither checked nor summarized.

One JSON line per program goes to --out; a rerun skips the programs already
recorded there with the check that they get now, and retries ERROR records (and,
with --retry-timeouts, TIMEOUT records and full checks that took too long and were
followed by the shorter one). The summary (verdicts and sizes per
language and origin, with the origin of every program taken from the current tree,
so that a change of the rules in kind() needs no new check) is printed, and with --table and --macros it is also written
as a LaTeX table and as macros for the paper.
"""
import argparse
import hashlib
import json
import os
import re
import signal
import statistics
import subprocess
import sys
import time
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ROOTS = ['benchmarks', 'brasp/examples', 'crasp/examples']
PRUNE = {'target', '.git', 'node_modules'}
PRECISION = {'brasp': 1, 'crasp': 0}
DONE = ('AGREES', 'DISAGREES', 'UNSUPPORTED', 'UNCHECKED', 'SKIPPED', 'TIMEOUT')
SHORT_WORDS = 30
SHORT = ['--check-length', '4', '--max-words', str(SHORT_WORDS), '--random-words', '3', '--max-length', '12']
KINDS = ('reference', 'learned', 'generated')
# The comment by which a placeholder file says that it only stands in for a missing program.
PLACEHOLDER = re.compile(rb'^[ \t]*//[ \t]*STUB\b', re.M)


def program_files(roots):
    """The B-RASP and C-RASP programs under roots, relative to ROOT: the files of
    candidate_files(roots) that are not placeholders."""
    return [p for p in candidate_files(roots) if not placeholder(p)]


def candidate_files(roots):
    """The B-RASP and C-RASP files under roots, relative to ROOT. In a git checkout these
    are the files that git tracks or would track: an ignored directory, such as old local
    results, does not count. Elsewhere (the archive) every file outside PRUNE counts."""
    if (ROOT / '.git').exists():
        listed = subprocess.run(['git', 'ls-files', '-z', '--cached', '--others', '--exclude-standard', '--',
                                 *roots], cwd=ROOT, capture_output=True, check=True).stdout.decode()
        return sorted({p for p in listed.split('\0') if p.endswith(('.brasp', '.crasp')) and (ROOT / p).is_file()})
    paths = []
    for root in roots:
        for dirpath, dirnames, filenames in os.walk(ROOT / root):
            dirnames[:] = sorted(d for d in dirnames if d not in PRUNE)
            paths += [Path(dirpath, name).relative_to(ROOT).as_posix()
                      for name in filenames if name.endswith(('.brasp', '.crasp'))]
    return sorted(paths)


def placeholder(path):
    """Whether the file at path (relative to ROOT) is a placeholder for a missing program,
    such as the C-RASP examples that only give the C-RASP learner the alphabet of a target
    without a reference program. Such files say so in a leading comment that starts with STUB."""
    try:
        with open(ROOT / path, 'rb') as f:
            return bool(PLACEHOLDER.search(f.read(4096)))
    except FileNotFoundError:
        return False


def discover(roots):
    """Distinct programs: (representative path, language, number of copies, origin)."""
    groups = defaultdict(list)
    for path in program_files(roots):
        groups[(path.rsplit('.', 1)[1], hashlib.sha1((ROOT / path).read_bytes()).hexdigest())].append(path)
    return sorted((min(paths), lang, len(paths), origin(paths)) for (lang, _), paths in groups.items())


def origin(paths):
    """reference: written by hand; generated: parameterized verification instances and
    random programs; learned: found only in result directories. A program counts as
    the first of these that one of its copies is (result directories also hold copies
    of the inputs of a run)."""
    kinds = {kind(path) for path in paths}
    return next(k for k in ('reference', 'generated', 'learned') if k in kinds)


def kind(path):
    name = path.rsplit('/', 1)[-1]
    if path.startswith('brasp/examples/brasp/') and ('__' in name or path.count('/') > 3 and
                                                     path.split('/')[3] not in ('dyck', 'regression')):
        return 'generated'
    # Result directories also keep copies of the parameterized instances that a run used
    # (results/families-*, results/scaling/, results/*/families/).
    if '/results/families-' in path or '/results/scaling/' in path or '/families/' in path:
        return 'generated'
    return 'learned' if '/results/' in path else 'reference'


def reclassify(records, roots=ROOTS):
    """The records with the origin of every program as the current tree gives it, without
    the records of placeholder files (the runs of 2026-12-27 checked them as programs)."""
    current = {path: kind for path, _, _, kind in discover(roots)}
    return [dict(r, origin=current.get(r['input'], r['origin'])) for r in records if not placeholder(r['input'])]


def has_output(path):
    """C-RASP programs name their output Out; other tools' inputs may not."""
    return any(line.split('=')[0].strip().lower() == 'out'
               for line in (ROOT / path).read_text().splitlines() if '=' in line)


def letters(path):
    """The number of letters that the program declares (0 without an alphabet line). Split
    at blanks only: the largest alphabets include control characters that str.split() drops."""
    m = re.search(r'^[ \t]*alphabet\b[ \t]*:?(.*)$', (ROOT / path).read_text(), re.I | re.M)
    return len([x for x in re.split(r'[ \t]+', m.group(1)) if x]) if m else 0


def short_check(path, large):
    """Programs of more than `large` bytes get the shorter check, unless its words would be
    the empty word alone (with 30 or more letters, already the words of length 1 are too many)."""
    return (ROOT / path).stat().st_size > large and letters(path) < SHORT_WORDS


def run(path, lang, copies, origin, timeout, check, large):
    record = {}
    if lang == 'crasp' and not has_output(path):
        record = {'verdict': 'SKIPPED', 'reason': 'no Out rule'}
        record.update(input=path, lang=lang, origin=origin, copies=copies)
        return record
    start = time.monotonic()
    short = check and short_check(path, large)
    base = [str(ROOT / 'raspv'), lang, 'translate', path, '--to', 'drasp', '--json',
            '--precision', str(PRECISION[lang])]
    command = base + ([] if check else ['--no-check']) + (SHORT if short else [])
    record, fallback = None, {}
    try:
        record = translate(command, timeout)
    except subprocess.TimeoutExpired:
        if check and not short:
            # A full check that does not finish in time is followed by the shorter one.
            short, fallback = True, {'full_check': f'took more than {timeout} s'}
            try:
                record = translate(base + SHORT, timeout)
            except subprocess.TimeoutExpired:
                pass
    if record is None:
        # The evaluators can be much slower than the translation on the largest
        # programs: keep the sizes of the translation and report the timeout.
        try:
            record = translate(base + ['--no-check'], timeout)
        except subprocess.TimeoutExpired:
            record = {'verdict': 'ERROR', 'error': f'the translation took more than {timeout} s'}
        if record['verdict'] == 'UNCHECKED':
            record.update(verdict='TIMEOUT', error=f'the check took more than {timeout} s')
    record.update(fallback, input=path, lang=lang, origin=origin, copies=copies, check='short' if short else 'full',
                  timeout=timeout, seconds=round(time.monotonic() - start, 1))
    return record


def translate(command, timeout):
    # A new session, so that a timeout also stops the evaluator that raspv starts.
    with subprocess.Popen(command, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                          start_new_session=True) as proc:
        try:
            stdout, stderr = proc.communicate(timeout=timeout)
        except subprocess.TimeoutExpired:
            os.killpg(proc.pid, signal.SIGKILL)
            proc.communicate()
            raise
    lines = [l for l in stdout.splitlines() if l.startswith('{')]
    record = json.loads(lines[-1]) if lines else {
        'verdict': 'ERROR', 'error': ([l for l in stderr.splitlines()
                                       if l.strip() and not l.startswith('Picked up')] or [''])[-1]}
    record['code'] = proc.returncode
    return record


def load(path):
    if not path.exists():
        return []
    return [json.loads(l) for l in path.read_text().splitlines() if l.strip()]


def latest(records):
    """The last record of every input."""
    last = {}
    for r in records:
        last[r['input']] = r
    return list(last.values())


def spread(values, tex=False):
    if not values:
        return '--'
    med = statistics.median(values)
    med = int(med) if med == int(med) else med
    return f'{number(med, tex)}/{number(max(values), tex)}'


def number(x, tex=True):
    """Thousands separated as in the paper (64{,}000)."""
    return f'{x:,}'.replace(',', '{,}') if tex else str(x)


def summarize(records, table=None, macros=None):
    records = [r for r in records if r['verdict'] != 'SKIPPED']
    groups = [(lang, kind) for lang in ('brasp', 'crasp') for kind in KINDS]
    name = {'brasp': 'B-RASP', 'crasp': 'C-RASP'}
    rows = []
    print(f'{"":20} {"programs":>8} {"agree":>6} {"disagree":>8} {"unsupp.":>7} {"timeout":>7} {"error":>5}   '
          f'{"ops med/max":>12} {"layers":>8} {"width med/max":>14} {"per pos.":>9}')
    for lang, kind in groups:
        rs = [r for r in records if r['lang'] == lang and r['origin'] == kind]
        v = Counter(r['verdict'] for r in rs)
        ok = [r for r in rs if r['verdict'] in ('AGREES', 'UNCHECKED', 'TIMEOUT')]
        row = dict(lang=lang, kind=kind, programs=len(rs), agree=v['AGREES'], disagree=v['DISAGREES'],
                   unsupported=v['UNSUPPORTED'], error=v['ERROR'], timeout=v['TIMEOUT'],
                   short=sum(r.get('check') == 'short' for r in rs),
                   ops=spread([r['operations'] for r in ok]), layers=spread([r['layers'] for r in ok]),
                   width=spread([r['width'] for r in ok]),
                   per_position=spread([r['width_per_position'] for r in ok if 'width_per_position' in r]),
                   tex={key: spread([r[field] for r in ok if field in r], tex=True) for key, field in
                        (('ops', 'operations'), ('layers', 'layers'), ('per_position', 'width_per_position'),
                         ('fixed', 'width_fixed'))},
                   pos=sum(r.get('uses_pos', False) for r in ok))
        rows.append(row)
        print(f'{name[lang] + " " + kind:20} {row["programs"]:>8} {row["agree"]:>6} {row["disagree"]:>8} '
              f'{row["unsupported"]:>7} {row["timeout"]:>7} {row["error"]:>5}   {row["ops"]:>12} {row["layers"]:>8} '
              f'{row["width"]:>14} {row["per_position"]:>9}')
    total = Counter(r['verdict'] for r in records)
    print(f'all: {len(records)} programs, ' + ', '.join(f'{k} {n}' for k, n in sorted(total.items())))
    if table:
        # Medians and maxima; the width of a program for the positions below T is a T + b.
        lines = [r'% Generated by benchmarks/drasp/drasp_check.py; do not edit.',
                 r'\begin{tabular}{@{}llrrrrrr@{}}\toprule',
                 r'& & & & & & \multicolumn{2}{c@{}}{Width $aT+b$}\\\cmidrule(l){7-8}',
                 r'& & Programs & Unsupp. & Operations & Layers & $a$ & $b$\\\midrule']
        for row in rows:
            if not row['programs']:
                continue
            label = r'\brasp' if row['lang'] == 'brasp' else r'\crasp'
            first = label if row['kind'] == KINDS[0] else ''
            t = row['tex']
            lines.append(f'{first} & {row["kind"]} & {number(row["programs"])} & {number(row["unsupported"])} & '
                         f'{t["ops"]} & {t["layers"]} & {t["per_position"]} & {t["fixed"]}\\\\')
        lines += [r'\bottomrule', r'\end{tabular}']
        Path(table).write_text('\n'.join(lines) + '\n')
        print(f'wrote {table}')
    if macros:
        out = [r'% Generated by benchmarks/drasp/drasp_check.py; do not edit.']
        def macro(key, value):
            out.append(f'\\newcommand{{\\Drasp{key}}}{{{number(value)}}}')
        macro('Programs', len(records))
        macro('Agree', total['AGREES'])
        macro('Disagree', total['DISAGREES'])
        macro('Unsupported', total['UNSUPPORTED'])
        macro('Short', sum(row['short'] for row in rows))
        macro('Timeout', total['TIMEOUT'])
        for row in rows:
            key = ('B' if row['lang'] == 'brasp' else 'C') + row['kind'].capitalize()
            macro(key + 'Programs', row['programs'])
            macro(key + 'Unsupported', row['unsupported'])
        Path(macros).write_text('\n'.join(out) + '\n')
        print(f'wrote {macros}')
    return total


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n\n')[0])
    ap.add_argument('--out', type=Path, default=ROOT / 'benchmarks/drasp/results/check.jsonl')
    ap.add_argument('-j', '--jobs', type=int, default=max(1, (os.cpu_count() or 2) // 2))
    ap.add_argument('--timeout', type=int, default=1800, help='seconds per program (default 1800)')
    ap.add_argument('--no-check', action='store_true', help='only translate and measure')
    ap.add_argument('--large', type=int, default=8000,
                    help='programs with more bytes and fewer than 30 letters get the shorter check (default 8000)')
    ap.add_argument('--retry-timeouts', action='store_true',
                    help='check again the programs whose last check took too long: a TIMEOUT, or a full check '
                         'that was followed by the shorter one')
    ap.add_argument('--summarize-only', action='store_true')
    ap.add_argument('--table', help='write the LaTeX table here')
    ap.add_argument('--macros', help='write LaTeX macros here')
    ap.add_argument('roots', nargs='*', default=ROOTS, help='directories to search (default: %(default)s)')
    a = ap.parse_args()
    if not a.summarize_only:
        programs = discover(a.roots)
        # A program is done if its last record has a final verdict, from the check that the
        # program gets now or from the shorter check after the full one took too long (a
        # record without a check is from a program that was skipped).
        planned = {p[0]: 'short' if short_check(p[0], a.large) else 'full' for p in programs}
        done = {r['input'] for r in latest(load(a.out)) if r['verdict'] in DONE and
                not (a.retry_timeouts and (r['verdict'] == 'TIMEOUT' or 'full_check' in r)) and
                (a.no_check or 'full_check' in r or r.get('check', planned.get(r['input'])) == planned.get(r['input']))}
        todo = [p for p in programs if p[0] not in done]
        print(f'{len(programs)} distinct programs, {len(todo)} to check', file=sys.stderr)
        # Build the jar and the classpaths of the evaluators once before the workers
        # start, so that they do not build them concurrently.
        subprocess.run([str(ROOT / 'raspv'), 'build'], cwd=ROOT, capture_output=True)
        a.out.parent.mkdir(parents=True, exist_ok=True)
        with open(a.out, 'a') as out, ThreadPoolExecutor(a.jobs) as pool:
            futures = [pool.submit(run, *p, a.timeout, not a.no_check, a.large) for p in todo]
            for k, f in enumerate(as_completed(futures), 1):
                record = f.result()
                out.write(json.dumps(record) + '\n')
                out.flush()
                if record['verdict'] not in ('AGREES', 'UNSUPPORTED', 'UNCHECKED', 'SKIPPED') or k % 100 == 0:
                    print(f'[{k}/{len(todo)}] {record["verdict"]} {record["input"]}', file=sys.stderr)
    total = summarize(reclassify(latest(load(a.out)), a.roots), a.table, a.macros)
    return 1 if total['DISAGREES'] or total['ERROR'] else 0


if __name__ == '__main__':
    sys.exit(main())
