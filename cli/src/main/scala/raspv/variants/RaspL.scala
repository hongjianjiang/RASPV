package raspv.variants

import scala.collection.mutable

/** RASP-L (Zhou et al., What Algorithms can Transformers Learn?, ICLR 2024) in
  * the syntax of its reference implementation np_rasp. A file defines
  *
  *   alphabet = {"a": 0, "b": 1}
  *   def accept(x): ...
  *
  * and a word is accepted when the last entry of accept(x) is not 0. Integers
  * are unbounded here, while RASP-L stores them in 8 bits. */
object RaspL:
  import Vec.*

  private final case class Selector(key: Vec, query: Vec, pred: Pred)

  def parse(source: String, function: String = "accept", maxLength: Option[Int] = None): Program =
    val globals = mutable.HashMap.empty[String, Any]
    val py = PythonEvaluator(globals)
    val x = Token()
    library(py, globals)
    py.top(MiniPython.parse(source + "\n"))
    val alphabet = globals.get("alphabet") match
      case Some(m: Map[?, ?]) => m.toList.map((l, v) => py.value(v) -> l.toString).sortBy(_._2)
      case _ => throw VariantError("""the program must set alphabet, for example alphabet = {"a": 0, "b": 1}""")
    if alphabet.map(_._1).distinct.length != alphabet.length then throw VariantError("two letters have the same token")
    val f = globals.getOrElse(function, throw VariantError(s"no function $function(x)"))
    Program(alphabet, None, maxLength, py.vec(py.call(f, List(x))))

  private def library(py: PythonEvaluator, g: mutable.Map[String, Any]): Unit =
    val pos = Pos()
    def full(v: Any): Vec = py.vec(v)

    def bind(name: String, params: (String, Option[Any])*)(f: Map[String, Any] => Any): Unit =
      g(name) = py.Closure(name, params.toList, env => f(env.toMap))
    def req(names: String*) = names.map(_ -> Option.empty[Any])

    def pred(f: Any): Pred =
      val memo = mutable.HashMap.empty[(Value, Value), Boolean]
      (q, k) => memo.getOrElseUpdate((q, k), py.truthy(py.call(f, List(k, q))))
    def pointwise(vs: List[Vec], f: Any): Vec =
      if vs.forall(py.finite) then MapV(vs, xs => py.value(py.call(f, xs)))
      else
        // Counts and positions are unbounded: run the function on the vectors themselves.
        try py.vec(py.call(f, vs))
        catch case _: VariantError => MapV(vs, xs => py.value(py.call(f, xs)))
    def width(s: Selector): Vec = Sum(s.key, s.query, const(1L), s.pred)
    def reduce(s: Selector, v: Vec, default: Any, op: String): Vec =
      val r = op match
        case "mean" => Reduce.Mean
        case "max"  => Reduce.Max
        case "min"  => Reduce.Min
        case _      => throw VariantError(s"unknown reduction '$op'")
      Reduced(r, s.key, s.query, v, s.pred, Values.num(py.value(default)))
    val equal: Pred = (q, k) => q == k
    val always: Pred = (_, _) => true
    val one = const(1L)
    def firsts(x: Vec, q: Vec, default: Any, op: String) = reduce(Selector(x, q, equal), pos, default, op)
    def at(x: Vec, idx: Vec, default: Any) = reduce(Selector(pos, idx, equal), x, default, "mean")
    def shift(x: Vec, n: Any, default: Any): Vec =
      val k = Values.num(py.value(n))
      if k < 0 then throw VariantError("shift_right to the left")
      if !py.finite(x) then throw VariantError("shift_right of a count or a position")
      Shift(x, k.toInt, py.value(default))

    bind("full", req("x", "const")*)(e => full(e("const")))
    g("fill") = g("full")
    bind("indices", req("x")*)(_ => pos)
    bind("tok_map", req("x", "func")*)(e => pointwise(List(py.vec(e("x"))), e("func")))
    bind("seq_map", req("x", "y", "func")*)(e => pointwise(List(py.vec(e("x")), py.vec(e("y"))), e("func")))
    bind("select", (req("k", "q", "pred") :+ ("causal" -> Some(true)))*) { e =>
      if !py.truthy(e("causal")) then throw VariantError("only causal selectors are supported")
      Selector(py.vec(e("k")), py.vec(e("q")), pred(e("pred")))
    }
    def selector(v: Any) = v match
      case s: Selector => s
      case _           => throw VariantError("expected a selector")
    bind("sel_width", req("A")*)(e => width(selector(e("A"))))
    for (name, op) <- List("aggr_mean" -> "mean", "aggr_max" -> "max") do
      bind(name, (req("A", "v") :+ ("default" -> Some(0L)))*)(e =>
        reduce(selector(e("A")), py.vec(e("v")), e("default"), op))
    bind("aggr", (req("A", "v") ++ Seq("default" -> Some(0L), "reduction" -> Some("mean")))*)(e =>
      reduce(selector(e("A")), py.vec(e("v")), e("default"), e("reduction").toString))
    bind("kqv", (req("k", "q", "v", "pred") ++ Seq("default" -> Some(0L), "reduction" -> Some("mean")))*)(e =>
      reduce(Selector(py.vec(e("k")), py.vec(e("q")), pred(e("pred"))), py.vec(e("v")), e("default"),
        e("reduction").toString))
    for (name, op) <- List("equals" -> "==", "leq" -> "<=", "lt" -> "<", "geq" -> ">=", "gt" -> ">") do
      bind(name, req("x", "y")*)(e => py.compare(op, e("x"), e("y")))
    bind("shift_right", (req("x", "n") :+ ("default" -> Some(0L)))*)(e => shift(py.vec(e("x")), e("n"), e("default")))
    bind("cumsum", req("bool_array")*) { e =>
      val b = py.vec(e("bool_array"))
      Sum(b, b, one, (_, k) => k != 0L)
    }
    bind("where", req("condition", "x_if", "y_else")*)(e => py.choose(e("condition"), e("x_if"), e("y_else")))
    bind("mask", (req("x", "bool_mask") :+ ("mask_val" -> Some(0L)))*)(e =>
      py.choose(e("bool_mask"), e("x"), e("mask_val")))
    bind("maximum", req("x")*)(e => { val x = py.vec(e("x")); reduce(Selector(x, x, always), x, 0L, "max") })
    bind("minimum", req("x")*)(e => { val x = py.vec(e("x")); reduce(Selector(x, x, always), x, 0L, "min") })
    bind("num_prev", req("x", "queries")*)(e => width(Selector(py.vec(e("x")), py.vec(e("queries")), equal)))
    bind("has_seen", req("x", "queries")*)(e =>
      reduce(Selector(py.vec(e("x")), py.vec(e("queries")), equal), one, 0L, "max"))
    bind("firsts", (req("x", "queries") :+ ("default" -> Some(-1L)))*)(e =>
      firsts(py.vec(e("x")), py.vec(e("queries")), e("default"), "min"))
    bind("lasts", (req("x", "queries") :+ ("default" -> Some(-1L)))*)(e =>
      firsts(py.vec(e("x")), py.vec(e("queries")), e("default"), "max"))
    bind("index_select", (req("x", "idx") :+ ("default" -> Some(0L)))*)(e =>
      at(py.vec(e("x")), py.vec(e("idx")), e("default")))
    bind("binary_mode", req("x")*) { e =>
      val x = py.vec(e("x"))
      py.compare(">", width(Selector(x, one, equal)), width(Selector(x, const(0L), equal)))
    }
    def induct(e: Map[String, Any], v: String): Vec =
      val k = shift(py.vec(e("k")), e("offset"), e("null_val"))
      at(py.vec(e(v)), firsts(k, py.vec(e("q")), e("null_val"), "min"), e("default"))
    val tail = Seq("offset" -> None, "default" -> Some(0L), "null_val" -> Some(-999L))
    bind("induct_kqv", (req("k", "q", "v") ++ tail)*)(induct(_, "v"))
    bind("induct", (req("k", "q") ++ tail)*)(induct(_, "k"))
