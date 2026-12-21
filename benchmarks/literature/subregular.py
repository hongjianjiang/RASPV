"""Subregular and counting languages with generated reference programs.

38 further languages for synthesis, in the classes of MLRegTest (van der Poel et
al., JMLR 2024): strictly local (SL), strictly piecewise (SP), their complements,
locally testable (LT), piecewise testable (PT), locally threshold testable (LTT)
and two mixed ones; all of these are star-free. Eight more need counting or
positions modulo a constant and have a C-RASP reference only.

A star-free language here is a Boolean formula over atoms, read at the end of the
word:

    ('F', u)      u occurs as a factor            ('F', u, t)  at least t times
    ('S', u)      u occurs as a subsequence
    ('P', u)      the word starts with u          ('X', u)     the word ends with u
    ('not', f)  ('and', f, g, ...)  ('or', f, g, ...)

`accepts`, `brasp` and `crasp` compile one formula into the ground truth and the
two reference programs, so the three agree by construction; check.py still scores
every program on its datasets.
"""
from __future__ import annotations

import random


# --- formulas -----------------------------------------------------------------

def F(u, t=1):
    return ('F', u, t)


def S(u):
    return ('S', u)


def P(u):
    return ('P', u)


def X(u):
    return ('X', u)


def Not(f):
    return ('not', f)


def And(*fs):
    return ('and', *fs)


def Or(*fs):
    return ('or', *fs)


def Iff(f, g):
    return Or(And(f, g), And(Not(f), Not(g)))


def Xor(f, g):
    return Or(And(f, Not(g)), And(Not(f), g))


def occurrences(word: str, u: str) -> int:
    return sum(word.startswith(u, i) for i in range(len(word) - len(u) + 1))


def subsequence(word: str, u: str) -> bool:
    it = iter(word)
    return all(symbol in it for symbol in u)


def accepts(f):
    kind = f[0]
    if kind == 'F':
        return lambda w: occurrences(w, f[1]) >= f[2]
    if kind == 'S':
        return lambda w: subsequence(w, f[1])
    if kind == 'P':
        return lambda w: w.startswith(f[1])
    if kind == 'X':
        return lambda w: w.endswith(f[1])
    parts = [accepts(g) for g in f[1:]]
    if kind == 'not':
        return lambda w: not parts[0](w)
    if kind == 'and':
        return lambda w: all(p(w) for p in parts)
    return lambda w: any(p(w) for p in parts)


class Builder:
    """Collects named rules once each and returns the name of a subformula."""

    def __init__(self):
        self.lines: list[str] = []
        self.names: dict[str, str] = {}

    def rule(self, key: str, name: str, body: str) -> str:
        if key not in self.names:
            self.names[key] = name
            self.lines.append(f'{name} = {body}')
        return self.names[key]


def brasp(alphabet: str, f) -> str:
    """B-RASP body (without header): attention is strict-past, position 0 is BOS."""
    b = Builder()

    def letter(x):
        return b.rule(f'is {x}', f'is_{x}', f'symbol {x}')

    def back(k, x):  # the symbol k positions back is x
        if k == 0:
            return letter(x)
        return b.rule(f'back {k} {x}', f'prev{k}_{x}', f'rightmost(true, {back(k - 1, x)}@j)')

    def occ(u):  # u ends here
        if len(u) == 1:
            return letter(u)
        return b.rule(f'occ {u}', f'occ_{u}', ' & '.join(back(len(u) - 1 - i, x) for i, x in enumerate(u)))

    def somewhere(name):  # name holds here or strictly before
        seen = b.rule(f'seen {name}', f'seen_{name}', f'rightmost({name}@j, true)')
        return b.rule(f'ever {name}', f'ever_{name}', f'{name} | {seen}')

    def atom(g):
        kind = g[0]
        if kind == 'F':
            u, t = g[1], g[2]
            current = occ(u)
            for n in range(2, t + 1):  # the n-th occurrence ends here
                seen = b.rule(f'seen {current}', f'seen_{current}', f'rightmost({current}@j, true)')
                current = b.rule(f'occ {u} {n}', f'occ{n}_{u}', f'{occ(u)} & {seen}')
            return somewhere(current)
        if kind == 'S':
            u = g[1]
            current = letter(u[0])
            for n in range(2, len(u) + 1):  # u[:n] is a subsequence that ends here
                seen = b.rule(f'seen {current}', f'seen_{current}', f'rightmost({current}@j, true)')
                current = b.rule(f'sub {u[:n]}', f'sub_{u[:n]}', f'{letter(u[n - 1])} & {seen}')
            return somewhere(current)
        if kind == 'X':
            return occ(g[1])
        if kind == 'P':
            u = g[1]
            b.rule('bos', 'is_bos', 'bos')
            position = 'is_bos'
            for n in range(1, len(u) + 1):  # BOS is n positions back: this is position n
                position = b.rule(f'pos {n}', f'pos{n}', f'rightmost(true, {position}@j)')
            start = b.rule(f'prefix {u}', f'prefix_{u}', f'{occ(u)} & {position}')
            return somewhere(start)
        raise ValueError(g)

    counter = [0]

    def formula(g):
        kind = g[0]
        if kind in ('F', 'S', 'P', 'X'):
            return atom(g)
        counter[0] += 1
        name = f'f{counter[0]}'
        if kind == 'not':
            body = f'!{formula(g[1])}'
        else:
            body = (' & ' if kind == 'and' else ' | ').join(formula(h) for h in g[1:])
        return b.rule(f'formula {g!r}', name, body)

    out = formula(f)
    return '\n'.join(b.lines) + f'\naccept = {out}'


def crasp(alphabet: str, f) -> str:
    """Complete C-RASP program. `#<(k) x = 1` holds iff x holds exactly k positions back."""
    b = Builder()
    anything = '(' + ' | '.join(alphabet) + ')'

    def occ(u):
        if len(u) == 1:
            return u
        parts = [f'(#<({len(u) - 1 - i}) {x} = 1)' for i, x in enumerate(u[:-1])] + [u[-1]]
        return b.rule(f'occ {u}', f'Occ{u.upper()}', ' & '.join(parts))

    def atom(g):
        kind = g[0]
        if kind == 'F':
            return b.rule(f'F {g[1]} {g[2]}', f'F{g[1].upper()}{g[2]}', f'({g[2]} <= #{occ(g[1])})')
        if kind == 'S':
            u = g[1]
            current = u[0]
            for n in range(2, len(u) + 1):
                got = b.rule(f'got {u[:n - 1]}', f'Got{u[:n - 1].upper()}', f'(1 <= #{current})')
                current = b.rule(f'sub {u[:n]}', f'Sub{u[:n].upper()}', f'{u[n - 1]} & (#<(1) {got} = 1)')
            return b.rule(f'S {u}', f'S{u.upper()}', f'(1 <= #{current})')
        if kind == 'X':
            return occ(g[1])
        if kind == 'P':
            u = g[1]
            start = b.rule(f'start {u}', f'Start{u.upper()}', f'{occ(u)} & (#{anything} = {len(u)})')
            return b.rule(f'P {u}', f'P{u.upper()}', f'(1 <= #{start})')
        raise ValueError(g)

    counter = [0]

    def formula(g):
        kind = g[0]
        if kind in ('F', 'S', 'P', 'X'):
            return atom(g)
        counter[0] += 1
        name = f'G{counter[0]}'
        if kind == 'not':
            body = f'!{formula(g[1])}'
        else:
            body = (' & ' if kind == 'and' else ' | ').join(formula(h) for h in g[1:])
        return b.rule(f'formula {g!r}', name, body)

    out = formula(f)
    return f"ALPHABET: {' '.join(alphabet)}\n\n" + '\n'.join(b.lines) + f'\nOut = {out}\n'


def repair_sampler(alphabet: str, member):
    """Positive words for sparse languages: a random word, then single-letter edits."""
    def sample(rng: random.Random, max_length: int):
        length = rng.randint(1, max_length)
        weights = [rng.random() ** 2 + 0.02 for _ in alphabet]
        word = rng.choices(alphabet, weights, k=length)
        for _ in range(4 * length + 20):
            if member(''.join(word)):
                return ''.join(word)
            word[rng.randrange(length)] = rng.choices(alphabet, weights)[0]
        return None
    return sample


# --- the star-free languages: name -> (alphabet, class, description, formula) ---

STAR_FREE = {
    'sl-no-ab': ('abc', 'SL', 'no factor ab', Not(F('ab'))),
    'sl-no-aa-bb': ('abc', 'SL', 'no factor aa and no factor bb', And(Not(F('aa')), Not(F('bb')))),
    'sl-no-abc': ('abc', 'SL', 'no factor abc', Not(F('abc'))),
    'sl-no-aab-bba': ('ab', 'SL', 'no factor aab and no factor bba', And(Not(F('aab')), Not(F('bba')))),
    'sl-no-abab': ('ab', 'SL', 'no factor abab', Not(F('abab'))),
    'sl-begin-a-no-bb': ('abc', 'SL', 'starts with a, no factor bb', And(P('a'), Not(F('bb')))),
    'sl-no-aba-end-b': ('ab', 'SL', 'no factor aba, ends with b', And(Not(F('aba')), X('b'))),
    'cosl-ab-or-ba': ('abc', 'coSL', 'factor ab or factor ba', Or(F('ab'), F('ba'))),
    'cosl-abc': ('abc', 'coSL', 'factor abc', F('abc')),
    'sp-no-ab': ('abc', 'SP', 'no subsequence ab', Not(S('ab'))),
    'sp-no-aa': ('abc', 'SP', 'no subsequence aa (at most one a)', Not(S('aa'))),
    'sp-no-abc': ('abc', 'SP', 'no subsequence abc', Not(S('abc'))),
    'sp-no-aba': ('ab', 'SP', 'no subsequence aba', Not(S('aba'))),
    'sp-no-abab': ('ab', 'SP', 'no subsequence abab', Not(S('abab'))),
    'cosp-aba': ('abc', 'coSP', 'subsequence aba', S('aba')),
    'cosp-ab-or-cb': ('abc', 'coSP', 'subsequence ab or subsequence cb', Or(S('ab'), S('cb'))),
    'lt-ab-not-ba': ('abc', 'LT', 'factor ab but no factor ba', And(F('ab'), Not(F('ba')))),
    'lt-ab-iff-ba': ('abc', 'LT', 'factor ab iff factor ba', Iff(F('ab'), F('ba'))),
    'lt-aba-not-bab': ('ab', 'LT', 'factor aba but no factor bab', And(F('aba'), Not(F('bab')))),
    'lt-aa-xor-bb': ('abc', 'LT', 'exactly one of the factors aa, bb', Xor(F('aa'), F('bb'))),
    'lt-begin-ab-end-ba': ('abc', 'LT', 'starts with ab and ends with ba', And(P('ab'), X('ba'))),
    'pt-ab-not-ba': ('abc', 'PT', 'subsequence ab but no subsequence ba', And(S('ab'), Not(S('ba')))),
    'pt-ab-iff-ba': ('abc', 'PT', 'subsequence ab iff subsequence ba', Iff(S('ab'), S('ba'))),
    'pt-abc-not-cba': ('abc', 'PT', 'subsequence abc but no subsequence cba', And(S('abc'), Not(S('cba')))),
    'pt-ab-xor-cb': ('abc', 'PT', 'exactly one of the subsequences ab, cb', Xor(S('ab'), S('cb'))),
    'ltt-two-ab': ('abc', 'LTT', 'at least two factors ab', F('ab', 2)),
    'ltt-one-ab': ('abc', 'LTT', 'exactly one factor ab', And(F('ab'), Not(F('ab', 2)))),
    'ltt-three-a': ('abc', 'LTT', 'at least three letters a', F('a', 3)),
    'ltt-two-aba': ('ab', 'LTT', 'at least two (possibly overlapping) factors aba', F('aba', 2)),
    'mix-ab-then-c': ('abc', 'LT+PT', 'factor ab and subsequence ca', And(F('ab'), S('ca'))),
}
assert len(STAR_FREE) == 30

# --- counting and modular languages: name -> (alphabet, regular, description, accepts, C-RASP body) ---

COUNTING = {
    'cnt-a-eq-2b': ('ab', False, '#a = 2 #b', lambda w: w.count('a') == 2 * w.count('b'),
                    'Ca = #a\nCb = #b\nOut = (Ca = Cb + Cb)'),
    'cnt-a-le-b-le-2a': ('ab', False, '#a <= #b <= 2 #a',
                         lambda w: w.count('a') <= w.count('b') <= 2 * w.count('a'),
                         'Ca = #a\nCb = #b\nOut = (Ca <= Cb) & (Cb <= Ca + Ca)'),
    'cnt-a-eq-b-plus-c': ('abc', False, '#a = #b + #c', lambda w: w.count('a') == w.count('b') + w.count('c'),
                          'Ca = #a\nCb = #b\nCc = #c\nOut = (Ca = Cb + Cc)'),
    'cnt-prefix-a-ge-b': ('ab', False, 'every prefix has at least as many a as b',
                          lambda w: all(w[:i].count('a') >= w[:i].count('b') for i in range(1, len(w) + 1)),
                          'Ca = #a\nCb = #b\nViol = (Ca < Cb)\nOut = (#Viol = 0)'),
    'cnt-ab-gt-ba': ('abc', False, 'more factors ab than factors ba',
                     lambda w: occurrences(w, 'ab') > occurrences(w, 'ba'),
                     'Ab = b & (#<(1) a = 1)\nBa = a & (#<(1) b = 1)\nOut = (#Ba < #Ab)'),
    'mod-len-3': ('ab', True, 'length divisible by 3', lambda w: len(w) % 3 == 0, 'Out = (%3 = 2)'),
    'mod-odd-pos-a': ('ab', True, 'a at every odd position (1-based)',
                      lambda w: all(c == 'a' for c in w[0::2]),
                      'Bad = b & (%2 = 0)\nOut = (#Bad = 0)'),
    'mod-even-len-end-a': ('ab', True, 'even length and last letter a',
                           lambda w: len(w) % 2 == 0 and w.endswith('a'), 'Out = a & (%2 = 1)'),
}
assert len(COUNTING) == 8
NAMES = list(STAR_FREE) + list(COUNTING)


def crasp_counting(name: str) -> str:
    alphabet, _, _, _, body = COUNTING[name]
    return f"ALPHABET: {' '.join(alphabet)}\n\n{body}\n"
