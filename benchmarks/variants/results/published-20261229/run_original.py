"""Labels that a published Transformer Program gives to the shortest counterexample of RASPV, by its own Python code.

    python3 -I run_original.py CLONE rasp|rasp_categorical_only 1|2
"""
import os
import sys

WORDS = {('rasp', '1'): '(((())()))', ('rasp_categorical_only', '1'): '((())(()()',
         ('rasp', '2'): '(()}', ('rasp_categorical_only', '2'): '((()})'}


def label(word):
    """T: balanced, P: a proper prefix of a balanced word, F: neither."""
    stack = []
    for c in word:
        if c in '({':
            stack.append(c)
        elif not stack or stack.pop() + c not in ('()', '{}'):
            return 'F'
    return 'P' if stack else 'T'


clone, kind, k = sys.argv[1:]
os.chdir(clone)  # the program reads its weights by a path relative to the repository
path = f'programs/{kind}/dyck{k}/dyck{k}.py'
source = open(path).read()
space = {}
exec(compile(source[:source.index('\nexamples = [')], path, 'exec'), space)  # everything but its own examples
word = WORDS[kind, k]
labels = [str(x) for x in space['run'](['<s>', *word])]
print('program', path)
print('word', word)
print('labels', ' '.join(labels))
print('label of the word', labels[-1])
print('correct label', label(word))
