#!/usr/bin/env python3
"""Draw random languages that no learner was developed on.

    python3 benchmarks/random_languages/draw.py              # writes data/, references/crasp/ and manifest.json

The draw is a function of --seed only; no learner is run or consulted. Four languages in each of eleven
classes, in this order, with 2 to 4 letters:

  sl      one or two forbidden factors of 2 to 4 letters
  sp      one or two forbidden subsequences of 2 to 4 letters
  co      one or two factors or subsequences of 2 to 4 letters, of which one must occur
  lt      two factors of 2 or 3 letters under a connective: and-not, or-not, exactly one, both or neither
  pt      the same with subsequences
  ltt     at least, at most, or exactly t occurrences (t from 2 to 4) of a factor of 1 to 3 letters
  ends    a prefix and a suffix of 1 to 3 letters, under "and" or "or", or one of them with a forbidden factor
  mixed   three atoms of any kind (factor, subsequence, prefix, suffix; 1 to 3 letters), each negated with
          probability 1/2, joined by two random connectives "and" / "or"
  count   c1 #x R c2 #y + k (or c1 #x + #z R c2 #y + k with three or more letters), R one of =, <=, <; c1, c2
          from 1 to 3 and k from 0 to 3
  mod     length r modulo m, m from 2 to 5; alone, or with a factor, subsequence or suffix of 1 or 2 letters
          under "and" or "or"
  nest    in every prefix 0 <= #a - #b <= h, h from 2 to 9; half of the time also #a = #b at the end

A drawn language is dropped, and the next one is drawn, if
  1. fewer than 1000 words of up to 20 letters, or fewer than 500 of 21 to 60 letters, are found on either
     side by the generator of ../literature (its data are balanced), or
  2. it is nearly trivial: on all short words, membership depends only on the first letter, the last letter
     and the set of letters of the word, or
  3. up to a renaming of the letters, it labels all recorded words of one of the 75 languages of the synthesis
     benchmark correctly, or agrees with an earlier drawn language on all short words and on the samples of both.

Every C-RASP reference is written by a compiler from the drawn formula. A second membership test, written with
regular expressions and running sums, must agree with the first on all recorded words; check.py runs the
references themselves.
"""
import argparse
import hashlib
import itertools
import json
import random
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / 'benchmarks/literature'))
import subregular as sub  # noqa: E402
from generate import balanced_split, exhaustive_split, write  # noqa: E402
from languages import Language  # noqa: E402

CLASSES = ('sl', 'sp', 'co', 'lt', 'pt', 'ltt', 'ends', 'mixed', 'count', 'mod', 'nest')
CONNECTIVES = {'and-not': lambda f, g: sub.And(f, sub.Not(g)), 'or-not': lambda f, g: sub.Or(f, sub.Not(g)),
               'xor': sub.Xor, 'iff': sub.Iff}


def draw(kind, rng):
    """(alphabet, formula)"""
    alphabet = 'abcd'[:rng.randint(2, 4)]

    def word(low, high):
        return ''.join(rng.choice(alphabet) for _ in range(rng.randint(low, high)))

    def atom(low, high, kinds='FSPX'):
        k = rng.choice(kinds)
        u = word(low, high)
        return ('F', u, 1) if k == 'F' else (k, u)

    def join(fs):
        return fs[0] if len(fs) == 1 else rng.choice((sub.And, sub.Or))(*fs)

    if kind in ('sl', 'sp'):
        fs = [sub.Not(atom(2, 4, 'F' if kind == 'sl' else 'S')) for _ in range(rng.randint(1, 2))]
        return alphabet, fs[0] if len(fs) == 1 else sub.And(*fs)
    if kind == 'co':
        fs = [atom(2, 4, 'FS') for _ in range(rng.randint(1, 2))]
        return alphabet, fs[0] if len(fs) == 1 else sub.Or(*fs)
    if kind in ('lt', 'pt'):
        k = 'F' if kind == 'lt' else 'S'
        return alphabet, CONNECTIVES[rng.choice(sorted(CONNECTIVES))](atom(2, 3, k), atom(2, 3, k))
    if kind == 'ltt':
        u, t = word(1, 3), rng.randint(2, 4)
        least, more = sub.F(u, t), sub.F(u, t + 1)
        return alphabet, rng.choice((least, sub.Not(more), sub.And(least, sub.Not(more))))
    if kind == 'ends':
        p, x, f = ('P', word(1, 3)), ('X', word(1, 3)), sub.Not(('F', word(2, 3), 1))
        return alphabet, rng.choice((sub.And(p, x), sub.Or(p, x), sub.And(p, f), sub.And(x, f)))
    if kind == 'mixed':
        fs = [atom(1, 3) for _ in range(3)]
        fs = [sub.Not(f) if rng.random() < 0.5 else f for f in fs]
        return alphabet, join([join(fs[:2]), fs[2]])
    if kind == 'count':
        letters = rng.sample(alphabet, len(alphabet))
        left = ((letters[0], rng.randint(1, 3)),)
        if len(alphabet) > 2 and rng.random() < 0.5:
            left += ((letters[2], 1),)
        return alphabet, ('count', left, rng.choice(('=', '<=', '<')), (letters[1], rng.randint(1, 3)), rng.randint(0, 3))
    if kind == 'mod':
        m = rng.randint(2, 5)
        f = ('len', m, rng.randrange(m))
        return alphabet, rng.choice((f, join([f, atom(1, 2, 'FSX')])))
    return alphabet, ('nest', rng.randint(2, 9), rng.random() < 0.5)


# -- membership, twice ------------------------------------------------------------------------------------------

def member(f):
    if f[0] == 'count':
        _, left, relation, (y, c), k = f
        op = {'=': int.__eq__, '<=': int.__le__, '<': int.__lt__}[relation]
        return lambda w: op(sum(n * w.count(x) for x, n in left), c * w.count(y) + k)
    if f[0] == 'len':
        return lambda w: len(w) % f[1] == f[2]
    if f[0] == 'nest':
        def nested(w):
            depth = 0
            for x in w:
                depth += (x == 'a') - (x == 'b')
                if not 0 <= depth <= f[1]:
                    return False
            return depth == 0 or not f[2]
        return nested
    if f[0] in ('not', 'and', 'or'):
        parts = [member(g) for g in f[1:]]
        if f[0] == 'not':
            return lambda w: not parts[0](w)
        return (lambda w: all(p(w) for p in parts)) if f[0] == 'and' else (lambda w: any(p(w) for p in parts))
    return sub.accepts(f)


def second(f):
    """The same test in other terms."""
    kind = f[0]
    if kind == 'count':
        _, left, relation, (y, c), k = f

        def compare(w):
            value = -k
            for x in w:
                value += sum(n for z, n in left if z == x) - (c if x == y else 0)
            return value == 0 if relation == '=' else value <= 0 if relation == '<=' else value < 0
        return compare
    if kind == 'len':
        return lambda w: re.fullmatch(f'(?:.{{{f[1]}}})*.{{{f[2]}}}', w) is not None
    if kind == 'nest':
        def nested(w):
            sums = list(itertools.accumulate((1 if x == 'a' else -1 if x == 'b' else 0) for x in w))
            return min(sums) >= 0 and max(sums) <= f[1] and (sums[-1] == 0 or not f[2])
        return nested
    if kind == 'not':
        g = second(f[1])
        return lambda w: not g(w)
    if kind in ('and', 'or'):
        gs = [second(g) for g in f[1:]]
        return lambda w: (min if kind == 'and' else max)(g(w) for g in gs)
    pattern = {'F': lambda: '.*' + ''.join(f'(?={f[1]}).+' for _ in range(f[2] - 1)) + f[1] + '.*', 'S': lambda: '.*' + '.*'.join(f[1]) + '.*',
               'P': lambda: f[1] + '.*', 'X': lambda: '.*' + f[1]}[kind]()
    if kind == 'F' and f[2] > 1:  # overlapping occurrences: one step to the right after each
        return lambda w: len(re.findall(f'(?={f[1]})', w)) >= f[2]
    return lambda w: re.fullmatch(pattern, w) is not None


# -- the C-RASP reference ------------------------------------------------------------------------------------------

def crasp(alphabet, f):
    head = f"ALPHABET: {' '.join(alphabet)}\n\n"
    if f[0] == 'count':
        _, left, relation, (y, c), k = f
        letters = sorted({x for x, _ in left} | {y})
        lhs = ' + '.join(f'C{x}' for x, n in left for _ in range(n))
        rhs = ' + '.join([f'C{y}'] * c + ([str(k)] if k else []))
        return head + ''.join(f'C{x} = #{x}\n' for x in letters) + f'Out = ({lhs} {relation} {rhs})\n'
    if f[0] == 'nest':
        return head + f'Ca = #a\nCb = #b\nBal = Ca - Cb\nViol = (Ca < Cb) | ({f[1]} < Bal)\n' + \
            ('Out = (Ca = Cb) & (#Viol = 0)\n' if f[2] else 'Out = (#Viol = 0)\n')
    if f[0] == 'len':
        return head + f'Out = (%{f[1]} = {(f[2] - 1) % f[1]})\n'
    if f[0] in ('and', 'or') and f[1][0] == 'len':
        rest = sub.crasp(alphabet, f[2]).split('\n\n', 1)[1].strip().splitlines()
        assert rest[-1].startswith('Out = ')
        rules = [r for r in rest[:-1] if r]
        return head + '\n'.join(rules + ['Rest = ' + rest[-1][6:], f'Len = (%{f[1][1]} = {(f[1][2] - 1) % f[1][1]})',
                                         f"Out = Len {'&' if f[0] == 'and' else '|'} Rest"]) + '\n'
    return sub.crasp(alphabet, f)


def text(f):
    kind = f[0]
    if kind == 'F':
        return f'factor {f[1]}' if f[2] == 1 else f'{f[2]} factors {f[1]}'
    if kind in 'SPX':
        return {'S': 'subsequence', 'P': 'prefix', 'X': 'suffix'}[kind] + ' ' + f[1]
    if kind == 'not':
        return f'not ({text(f[1])})'
    if kind in ('and', 'or'):
        return f' {kind} '.join(f'({text(g)})' for g in f[1:])
    if kind == 'len':
        return f'length {f[2]} mod {f[1]}'
    if kind == 'nest':
        return f'0 <= #a - #b <= {f[1]} in every prefix' + (', #a = #b' if f[2] else '')
    _, left, relation, (y, c), k = f
    return ' + '.join(f'{n} #{x}' for x, n in left) + f' {relation} {c} #{y} + {k}'


# -- the rules for dropping ------------------------------------------------------------------------------------------

def sampler(alphabet, f):
    if f[0] != 'nest':
        return sub.repair_sampler(alphabet, member(f))

    def walk(rng, longest):
        depth, out = 0, []
        for _ in range(rng.randint(1, longest)):
            x = rng.choice([x for x in alphabet if not (x == 'a' and depth == f[1]) and not (x == 'b' and depth == 0)])
            depth += (x == 'a') - (x == 'b')
            out.append(x)
        return ''.join(out) + ('b' * depth if f[2] else '')
    return walk


def nearly_trivial(short):
    seen = {}
    return all(seen.setdefault((w[0], w[-1], frozenset(w)), label) == label for label, w in short)


def known_languages():
    """The recorded words of the 75 languages: (set, name, letters, rows)."""
    runs = ROOT / 'benchmarks/drasp/references/manifest.json'
    for r in json.loads(runs.read_text())['references']:
        group, name = r['set'], r['language']
        base = ROOT / ('benchmarks/learning/' + group if group in ('classic', 'flare') else 'benchmarks/literature/data')
        letters = json.loads((base / 'manifest.json').read_text())['languages'][name]['alphabet'].split(',')
        rows = [(line[0] == '+', line[2:]) for f in sorted((base / name).glob('*.csv')) for line in f.read_text().splitlines() if len(line) > 2]
        assert len(rows) >= 20, (group, name)
        yield group, name, letters, rows


def renamings(letters, alphabet):
    if len(letters) == len(alphabet):
        for p in itertools.permutations(alphabet):
            yield str.maketrans(dict(zip(letters, p)))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('--seed', type=int, default=20270101)
    ap.add_argument('--per-class', type=int, default=4)
    ap.add_argument('--out', type=Path, default=HERE)
    a = ap.parse_args()
    known = list(known_languages())
    assert len(known) == 75, len(known)
    kept, dropped = [], []
    for kind in CLASSES:
        rng = random.Random(f'{a.seed}:{kind}')
        n = 0
        while n < a.per_class:
            alphabet, f = draw(kind, rng)
            accepts = member(f)
            language = Language(f'{kind}-{n + 1}', alphabet, accepts, (), False, False, text(f), sampler(alphabet, f))
            short = exhaustive_split(language, 40000, 20)
            data = random.Random(f'{a.seed}:{kind}:{text(f)}')

            def reason():
                if nearly_trivial(short):
                    return 'nearly trivial'
                train = balanced_split(language, data, 1, 20, 2000)
                test = balanced_split(language, data, 21, 60, 1000)
                for rows, size in ((train, 2000), (test, 1000)):
                    if sum(label for label, _ in rows) != size // 2 or len(rows) != size:
                        return 'too few words on one side'
                for group, name, letters, rows in known:
                    for t in renamings(letters, alphabet):
                        if all(accepts(w.translate(t)) == label for label, w in rows):
                            return f'same as {group}/{name}'
                for k in kept:
                    for t in renamings(k['alphabet'], alphabet):
                        back = {v: c for c, v in t.items()}
                        if all(accepts(w.translate(t)) == label for label, w in k['rows']) and \
                                all(k['accepts'](w.translate(back)) == label for label, w in short + train + test):
                            return f"same as {k['name']}"
                again = second(f)
                assert all(bool(again(w)) == label for label, w in short + train + test), (kind, f)
                kept.append({'name': language.name, 'class': kind, 'alphabet': alphabet, 'accepts': accepts, 'formula': f,
                             'text': text(f), 'rows': short + train + test, 'splits': {'train': train, 'test': test, 'exhaustive': short}})
                return None
            why = reason()
            print(f'{kind}: {text(f)}: {why or "kept"}', file=sys.stderr, flush=True)
            if why is None:
                n += 1
            else:
                dropped.append({'class': kind, 'alphabet': ','.join(alphabet), 'text': text(f), 'reason': why})
    (a.out / 'references/crasp').mkdir(parents=True, exist_ok=True)
    manifest = {'seed': a.seed, 'languages': {}, 'dropped': dropped}
    for k in kept:
        source = crasp(k['alphabet'], k['formula'])
        (a.out / 'references/crasp' / f"{k['name']}.crasp").write_text(source)
        entry = {'class': k['class'], 'alphabet': ','.join(k['alphabet']), 'description': k['text'], 'formula': k['formula'],
                 'reference_sha256': hashlib.sha256(source.encode()).hexdigest()}
        for split, rows in k['splits'].items():
            digest = write(a.out / 'data' / k['name'] / f'{split}.csv', rows)
            entry[split] = {'words': len(rows), 'positive': sum(label for label, _ in rows), 'sha256': digest}
        manifest['languages'][k['name']] = entry
        print(f"{k['name']:8} {len(k['alphabet'])} letters  {k['text']}")
    (a.out / 'data/manifest.json').write_text(json.dumps(manifest, indent=1) + '\n')
    print(f'{len(kept)} languages, {len(dropped)} dropped')


if __name__ == '__main__':
    main()
