package brasp

import BooleanExpression.*
import Subprogram.*

/** The evaluator's shortcuts (validation once per program, references in one pass, earlier values read in
  * place, chains of conjunctions and disjunctions merged) keep its answers. */
class BraspEvaluateSuite extends munit.FunSuite:
  test("references are listed from left to right, with repeats"):
    val score = And(List(Ref("a"), Or(List(Ref("b", Position.J), Not(Ref("a")))), Ref("c")))
    assertEquals(Brasp.referencesExpr(score), List(Ref("a"), Ref("b", Position.J), Ref("a"), Ref("c")))
    assertEquals(Brasp.references(RightmostAttention("d", score, Ref("c", Position.J))).map(_.name),
      List("a", "b", "a", "c", "c"))

  test("a malformed program fails on every evaluation"):
    val program = Program(List(SymbolNode("a", "x"), BooleanNode("b", Ref("c")), SymbolNode("c", "y")), "b")
    for _ <- 1 to 2 do
      intercept[BraspError](Brasp.accepts(program, Vector("x")))

  test("a long chain of operators reads every earlier value"):
    // f_k = !!f_{k-1}, so f_n = f_0 = (symbol a); g reads f_n at the rightmost earlier position where it holds.
    val n = 20000
    val chain = (1 to n).toList.map(k => BooleanNode(s"f_$k", Not(Not(Ref(s"f_${k - 1}")))))
    val g = RightmostAttention("g", Ref(s"f_$n", Position.J), Ref(s"f_$n", Position.J))
    val program = Program(SymbolNode("f_0", "a") :: chain ++ List(g), "g", Some(List("a", "b")))
    val values = Brasp.evaluate(program, Vector("b", "a", "b"))
    // Position 0 is BOS and word index r is position r + 1.
    assertEquals((0 to 3).map(values.at(s"f_$n", _)), Vector(false, false, true, false))
    assertEquals((0 to 3).map(values.at("g", _)), Vector(false, false, false, true))
    assert(Brasp.accepts(program, Vector("b", "a", "b")))
    assert(!Brasp.accepts(program, Vector("a")))

  test("flattening merges a chain of one operator into one, in order, and keeps the others"):
    val (a, b, c) = (Ref("a"), Ref("b", Position.J), Ref("c"))
    val nested = And(List(And(List(And(List(a, b)), Not(And(List(And(List(c)), a))))), Or(List(Or(List(b)), c))))
    assertEquals(Brasp.flatten(nested), And(List(a, b, Not(And(List(c, a))), Or(List(b, c)))))
    assertEquals(Brasp.flatten(RightmostAttention("d", nested, Or(List(Or(List(a, b)), c)))),
      RightmostAttention("d", Brasp.flatten(nested), Or(List(a, b, c))))

  /** Runs `body` on a thread with a large stack: the parser and the evaluator recurse through expressions. */
  def deep[A](body: => A): A =
    var result: Either[Throwable, A] = Left(IllegalStateException("not run"))
    val thread = Thread(null, () => result = try Right(body) catch case e: Throwable => Left(e), "deep", 256L << 20)
    thread.start()
    thread.join()
    result.fold(e => throw e, identity)

  test("a deep chain of binary conjunctions has the same values once flattened"):
    // score = (...((a@i & !b@j) & !b@j) ... & !b@j), 30,000 operators deep: a at i and no b at j;
    // value = a@j. The words list every combination of a and b up to length 6.
    val score = (1 to 30000).foldLeft[BooleanExpression](Ref("a"))((e, _) => And(List(e, Not(Ref("b", Position.J)))))
    val program = Program(List(SymbolNode("a", "a"), SymbolNode("b", "b"),
      RightmostAttention("f", score, Ref("a", Position.J)), BooleanNode("g", Or(List(Or(List(Ref("f"))), Ref("b"))))),
      "g", Some(List("a", "b")))
    // Without flattening: the rightmost earlier position that holds no b (BOS included), read at a position
    // with a; then g = f or b.
    def expected(w: Vector[String]): Boolean =
      val n = w.length
      val symbol = (k: Int) => if k == 0 then "" else w(k - 1)
      val f = n > 0 && symbol(n) == "a" && (0 until n).reverse.find(j => symbol(j) != "b").exists(j => symbol(j) == "a")
      f || (n > 0 && symbol(n) == "b")
    val ws = (0 to 6).flatMap(n => (0 until n).foldLeft(List(Vector.empty[String]))((ws, _) =>
      ws.flatMap(v => List(v :+ "a", v :+ "b"))))
    assertEquals(deep(ws.map(w => Brasp.accepts(program, w))), ws.map(expected))
