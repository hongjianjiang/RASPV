"""Compares RASPV with the published Transformer Programs' own Python code, on the authors' test words and on wrong words.

    python3 compare_original.py CLONE RASPV_ROOT TASK rasp|rasp_categorical_only

The test words are those that the authors' data_utils.py and scripts/rasp.sh give (seed 0). The wrong words are all of
them if there are at most 200 (found with RASPV); the test words of the other programs contain many. Also checks the
reference of the task against a direct definition on every word."""
import ast, itertools, os, subprocess, sys
from collections import Counter
import numpy as np, pandas as pd
from sklearn.model_selection import train_test_split

clone, root, task, kind = os.path.abspath(sys.argv[1]), os.path.abspath(sys.argv[2]), sys.argv[3], sys.argv[4]
ahead = {'sort', 'reverse'}  # tasks with </s>
symbols = '01234' if task in ahead else '012345'
longest = 6 if task in ahead else 7
program = f'{clone}/programs/{kind}/{task}/{task}.py'
reference = f'{root}/benchmarks/variants/references/{task}.rasp'


def raspv(file, words):
    r = subprocess.run([f'{root}/raspv', 'rasp', 'eval', file, '-', '--outputs', 'sequence'], input='\n'.join(words),
                       capture_output=True, text=True, check=True)
    return [line.split() for line in r.stdout.splitlines()]


def define(w):
    c = Counter(w)
    if task == 'sort': return sorted(w)
    if task == 'reverse': return list(w[::-1])
    if task == 'hist': return [str(c[x]) for x in w]
    if task == 'double_hist': return [str(sum(v == c[x] for v in c.values())) for x in w]
    order = sorted(c, key=lambda x: (-c[x], w.index(x)))
    return order + ['<s>'] * (len(w) - len(order))


words = [''.join(p) for n in range(1, longest + 1) for p in itertools.product(symbols, repeat=n)]
truth = dict(zip(words, map(define, words)))
assert raspv(reference, words) == list(truth.values())
print('reference: equal to the definition on all', len(words), 'words')

# The authors' data, by their own functions, without the imports of that file.
tree = ast.parse(open(f'{clone}/src/utils/data_utils.py').read())
tree.body = [x for x in tree.body if isinstance(x, ast.FunctionDef) and x.name in (f'make_{task}', 'get_unique')]
space = {'np': np, 'pd': pd, 'Counter': Counter, 'BOS': '<s>', 'EOS': '</s>', 'PAD': '<pad>'}
exec(compile(tree, 'data_utils.py', 'exec'), space)
for n in (2, 3, 4, 5):
    data = space['get_unique'](space[f'make_{task}'](vocab_size=8, dataset_size=n * 20000, min_length=1, max_length=8, seed=0))
    if len(data) >= 20000:
        data = data.iloc[:20000]
        break
train, test = train_test_split(data, test_size=0.1, random_state=0)
cut = slice(1, -1) if task in ahead else slice(1, None)
tests = [''.join(s[cut]) for s in test['sent']]
assert all(t[cut] == truth[w] for w, t in zip(tests, test['tags']))
print('data:', len(data), 'different words, lengths', dict(sorted(Counter(len(s[cut]) for s in data['sent']).items())), '; test words:', len(tests))

wrong = []
if (kind, task) in {('rasp', 'sort'), ('rasp', 'reverse'), ('rasp', 'hist'), ('rasp_categorical_only', 'sort'), ('rasp_categorical_only', 'reverse')}:
    ours = raspv(program, words)
    wrong = [w for w, o in zip(words, ours) if o != truth[w]]
    print('all wrong words:', len(wrong), ' '.join(wrong))

os.chdir(clone)  # the program reads its weights by a path relative to the repository
source = open(program).read()
space = {}
exec(compile(source[:source.index('\nexamples = [')], program, 'exec'), space)  # everything but its own examples
ours = raspv(program, tests + wrong)
original = [[str(x) for x in space['run'](['<s>', *w] + (['</s>'] if task in ahead else []))][cut] for w in tests + wrong]
different = [w for w, a, b in zip(tests + wrong, ours, original) if a != b]
print('original code and RASPV: equal on', len(ours) - len(different), 'of', len(ours), 'words', *different[:5])
k = len(tests)
cells = [a == b for w, o in zip(tests, original) for a, b in zip(o, truth[w])]
print(f'test words, original code: {100 * np.mean(cells):.2f}% of the positions and',
      f'{100 * np.mean([o == truth[w] for w, o in zip(tests, original)]):.2f}% of the words are right')
