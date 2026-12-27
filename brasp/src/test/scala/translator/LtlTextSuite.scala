package brasp

import brasp.Formula.*

/** The `.ltl` parser on the long parenthesized chains of generated inputs (two_var monotone_past). */
class LtlTextSuite extends munit.FunSuite:
  private def parse(expression: String): Formula =
    LtlText.parse(s"logic past-strict\nalphabet a b\noutput := $expression\nevaluate at i = |w|\n").output

  private def symbol(name: String): Formula = Atom(AtomKind.SymbolAtom, Position.I, Some(name))
  private val a = symbol("a")
  private val b = symbol("b")

  test("nested chains of one operator parse to one n-ary formula") {
    for text <- List(
        "sym(a)@i & sym(b)@i & sym(a)@i & sym(b)@i",
        "(((sym(a)@i & sym(b)@i) & sym(a)@i) & sym(b)@i)",
        "(sym(a)@i & (sym(b)@i & (sym(a)@i & sym(b)@i)))",
        "((sym(a)@i & sym(b)@i) & ((sym(a)@i) & sym(b)@i))")
    do assertEquals(parse(text), Conjunction(List(a, b, a, b)), text)
    assertEquals(parse("((sym(a)@i | sym(b)@i) & sym(a)@i) | sym(b)@i"),
      Disjunction(List(Conjunction(List(Disjunction(List(a, b)), a)), b)))
    assertEquals(parse("!((sym(a)@i & sym(b)@i)) & (((sym(a)@i & sym(b)@i)) S (sym(b)@i))"),
      Conjunction(List(Negation(Conjunction(List(a, b))), Since(Position.I, Position.J, Conjunction(List(a, b)), b))))
  }

  test("a left-nested chain of 300,001 operands needs neither a deep stack nor quadratic time") {
    val n = 300000
    parse("(" * n + "sym(a)@i" + " & sym(b)@i)" * n) match
      case Conjunction(operands) => assertEquals(operands.length, n + 1)
      case _                     => fail("expected one conjunction")
  }
