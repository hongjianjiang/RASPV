package raspv.variants

import java.nio.file.{Files, Path}
import scala.collection.mutable
import Synthesis.{B, N}
import Synthesis.B.*, Synthesis.N.*

/** Writes learned facts as a Transformer Program without scores for positions, in our own form (Helpers.causal).
  *
  * The shape: every variable is the word, or
  *  - a table of one or two earlier variables with the values 0 and 1, which compares counts with constants only;
  *  - what an attention head reads (select_closest and aggregate) at the position before, or at the nearest position with
  *    a key, where a letter with that key reads <s> and thus never competes with an earlier match;
  *  - a count (select and aggregate_sum over ones) of the positions so far whose value is in a set or, for the word, is the
  *    letter here.
  * The label is the largest sum of scores: by value for the word, heads and tables, by size for counts. T has to beat
  * every other label. F stands for the facts about finitely many values; each of F1, F2, ... is one linear inequality over
  * counts. So counts are compared with each other only at the last letter, and only in a conjunction. The number of heads,
  * tables and layers is not bounded. */
object TransformerDialect extends Synthesis.Dialect("transformer-program", "py"):
  override def own = true
  override def look = true
  override def residues = false
  override def inner(b: B): Boolean = b match
    case Cmp(ts, _, _) => ts.length == 1
    case _             => true

  override def exhausted: Option[String] = Some("no Transformer Program among the candidates fits all samples; the search does not " +
    "try all programs of its shape, so this does not show that there is none")

  override def check(alphabet: List[String], out: String): Unit =
    if !out.endsWith(".py") then throw VariantError("the file of a Transformer Program must end in .py")
    if out.exists(c => c == '"' || c == '\\' || c < ' ') then throw VariantError("the file name of a Transformer Program may not contain quotes")
    // Our reader numbers the symbols of the weights file from a.
    if alphabet.sorted != alphabet.indices.map(i => ('a' + i).toChar.toString).toList then
      throw VariantError("a learned Transformer Program needs the letters a, b, c, ... without a gap as its alphabet")

  def print(alphabet: List[String], accept: B): String = Writer(alphabet, "program").write(accept)._1
  override def write(file: Path, alphabet: List[String], accept: B): Unit =
    check(alphabet, file.toString)
    val name = file.getFileName.toString.stripSuffix(".py")
    val (program, weights) = Writer(alphabet, name).write(accept)
    Files.writeString(file, program)
    Files.writeString(file.resolveSibling(name + "_weights.csv"), weights)

  private val Bos = "<s>"

  /** A vector of the program: its values (none for a count), and the value at <s>, which no word changes. */
  private final class Variable(val name: String, val values: Vector[Any], val bos: Any):
    def number = values.isEmpty

  /** A truth value as a function of variables; of a count it only tells the values below its cut and the rest apart. */
  private final class Fact(val of: Vector[Variable], val cut: Map[Variable, Int], val f: Map[Variable, Any] => Boolean):
    def domain(v: Variable): Vector[Any] = if v.number then (0 to cut(v)).toVector else v.values
    def rows: Vector[Map[Variable, Any]] =
      of.foldLeft(Vector(Map.empty[Variable, Any]))((rs, v) => rs.flatMap(r => domain(v).map(x => r + (v -> x))))
    def atBos: Boolean = f(of.map(v => v -> v.bos).toMap)
    /** Without the variables that make no difference. */
    def reduced: Fact = of.find(v => rows.forall(r => f(r) == f(r + (v -> domain(v).head)))) match
      case Some(v) => val x = domain(v).head; Fact(of.filter(_ ne v), cut - v, r => f(r + (v -> x))).reduced
      case None    => this

  private final class Writer(alphabet: List[String], name: String):
    private val lines = mutable.ListBuffer.empty[String]
    private val word = Variable("tokens", (Bos :: alphabet).toVector, Bos)
    private val made = mutable.HashMap.empty[String, Any]
    private val numbers = mutable.HashMap.empty[String, Int]

    private def fresh(kind: String): String = { numbers(kind) = numbers.getOrElse(kind, 0) + 1; s"${kind}_${numbers(kind)}" }
    /** One variable or function for each definition; `code` gives the lines for its name. */
    private def define[A](kind: String, key: String)(code: String => (List[String], A)): A =
      made.getOrElseUpdate(s"$kind $key", {
        val n = fresh(kind)
        val (ls, a) = code(n)
        lines ++= ls
        a }).asInstanceOf[A]

    private def show(x: Any) = x match { case s: String => s"\"$s\""; case n => n.toString }
    private def set(xs: Iterable[Any]) = xs.map(show).mkString("{", ", ", "}")
    /** Is the argument x one of these values? The last value of a count stands for all larger ones. */
    private def in(x: String, v: Variable, domain: Vector[Any], chosen: Set[Any]): String =
      if chosen.size == domain.size then "True"
      else if chosen.isEmpty then "False"
      else if !v.number then s"$x in ${set(domain.filter(chosen))}"
      else
        val n = chosen.size
        if domain.take(n).forall(chosen) then s"$x < $n"
        else if domain.takeRight(n).forall(chosen) then s"$x >= ${domain.size - n}"
        else if chosen(domain.last) then s"$x not in ${set(domain.filterNot(chosen))}"
        else s"$x in ${set(domain.filter(chosen))}"

    /** A table for the fact. Where it reads the word, it gives 0 at <s>. */
    private def table(fact: Fact): Variable =
      val x = if fact.of.isEmpty then Fact(Vector(word), Map.empty, fact.f) else fact
      def f(r: Map[Variable, Any]) = r.get(word) != Some(Bos) && x.f(r)
      def give(c: String) = c match { case "True" => "return 1"; case "False" => "return 0"; case _ => s"return 1 if $c else 0" }
      val (args, body) = x.of match
        case Vector(v) => (List("x"), List(give(in("x", v, x.domain(v), x.domain(v).filter(a => f(Map(v -> a))).toSet))))
        case Vector(v, w) =>
          val rows = x.domain(v).groupBy(a => x.domain(w).filter(b => f(Map(v -> a, w -> b))).toSet).toVector
            .sortBy((_, as) => (as.size, x.domain(v).indexOf(as.head)))
          (List("x", "y"), rows.init.flatMap((bs, as) =>
            List(s"if ${in("x", v, x.domain(v), as.toSet)}:", "    " + give(in("y", w, x.domain(w), bs)))).toList
            :+ give(in("y", w, x.domain(w), rows.last._1)))
        case _ => throw IllegalStateException("a table of more than two variables")
      val names = x.of.map(_.name)
      define("table", names.mkString(" ") + body.mkString("\n", "\n", "")) { n =>
        val rule = n.replace("table", "rule")
        val source = if names.length == 1 then names.head else names.mkString("zip(", ", ", ")")
        val all = args.mkString(", ")
        (s"def $rule($all):" :: body.map("    " + _) ::: List(s"$n = [$rule($all) for $all in $source]"),
          Variable(n, Vector(0, 1), if f(x.of.map(v => v -> v.bos).toMap) then 1 else 0)) }
    private def isOne(v: Variable) = Fact(Vector(v), Map.empty, _(v) == 1)

    private def join(x: Fact, y: Fact, op: (Boolean, Boolean) => Boolean): Fact =
      val of = (x.of ++ y.of).distinct
      if of.length > 2 then
        if x.of.length >= y.of.length then join(isOne(table(x)), y, op) else join(x, isOne(table(y)), op)
      else Fact(of, of.filter(_.number).map(v => v -> (x.cut.getOrElse(v, 0) max y.cut.getOrElse(v, 0))).toMap,
        r => op(x.f(r), y.f(r))).reduced

    /** The same fact about one variable with finitely many values, and false at <s>. */
    private def single(x: Fact): (Variable, Set[Any]) =
      if x.of.isEmpty || x.of == Vector(word) then
        (word, word.values.filter(a => a != Bos && x.f(Map(word -> a))).toSet)
      else if x.of.length == 1 && !x.of.head.number && !x.atBos then
        (x.of.head, x.of.head.values.filter(a => x.f(Map(x.of.head -> a))).toSet)
      else
        val t = isOne(table(x))
        (if t.atBos then table(join(t, letter(_ != Bos), _ && _)) else t.of.head, Set(1))
    private def letter(f: Any => Boolean) = Fact(Vector(word), Map.empty, r => f(r(word)))

    private def predicate(body: List[String]): String =
      define("match", body.mkString("\n"))(n => (s"def $n(query, key):" :: body.map("    " + _), n))
    private def read(selector: String, v: Variable): Variable =
      define("seen", s"$selector ${v.name}")(n => (List(s"$n = aggregate($selector, ${v.name})"), Variable(n, v.values, v.bos)))
    /** All positions match, so that the one before is the closest. */
    private def before(v: Variable): Variable =
      val p = predicate(List("return True"))
      read(define("head", p)(n => (List(s"$n = select_closest(tokens, tokens, $p)"), n)), v)
    private def previous(x: Fact): Fact = { val (v, ks) = single(x); val w = before(v); Fact(Vector(w), Map.empty, r => ks(r(w))).reduced }

    private def number(n: N): Variable = n match
      case Own => counter("tokens", List("return query == key"), 1)
      case Pos => number(Count(Or(Tok(0), Not(Tok(0)))))
      case Count(x) =>
        val (v, ks) = single(fact(x))
        counter(v.name, List(s"return ${in("key", v, v.values, ks)}"), 0)
    private def counter(key: String, test: List[String], bos: Int): Variable =
      val p = predicate(test)
      define("count", s"$key $p") { n =>
        val s = n.replace("count", "several")
        (List(s"$s = select($key, tokens, $p)", s"$n = aggregate_sum($s, ones)"), Variable(n, Vector.empty, bos)) }

    private val facts = mutable.HashMap.empty[B, Fact]
    private def fact(e: B): Fact = facts.getOrElseUpdate(e, e match
      case Tok(l)     => letter(_ == alphabet(l))
      case Start      => val w = before(word); Fact(Vector(w), Map.empty, _(w) == Bos)
      case Not(x)     => val y = fact(x); Fact(y.of, y.cut, r => !y.f(r))
      case And(x, y)  => join(fact(x), fact(y), _ && _)
      case Or(x, y)   => join(fact(x), fact(y), _ || _)
      case Prev(x)    => previous(fact(x))
      case Ever(x)    => compared(1, Count(x), -1, _ >= 0)
      case Cmp(List((c, n)), k, equal) => compared(c, n, k, if equal then _ == 0 else _ <= 0)
      case Look(true, k, v) =>
        // The value at the nearest position with the key up to this one, and then the one before.
        val ((key, ks), (value, vs)) = (single(fact(k)), single(fact(v)))
        val (here, now) = (Fact(Vector(key), Map.empty, r => ks(r(key))), Fact(Vector(value), Map.empty, r => vs(r(value))))
        val p = predicate(List(s"if ${in("query", key, key.values, ks)}:", "    return False", s"return ${in("key", key, key.values, ks)}"))
        val w = read(define("head", s"${key.name} $p")(n => (List(s"$n = select_closest(${key.name}, ${key.name}, $p)"), n)), value)
        previous(join(join(here, now, _ && _), join(here, Fact(Vector(w), Map.empty, r => vs(r(w))), !_ && _), _ || _))
      // The first position with the key is the one at which there is one so far.
      case Look(false, k, v) => fact(Prev(Ever(And(And(k, Cmp(List(1 -> Count(k)), -1, true)), v))))
      case Mod(_, _) | Cmp(_, _, _) => throw IllegalStateException("not in the shape of the learned Transformer Programs"))
    private def compared(c: Int, n: N, k: Int, test: Int => Boolean): Fact =
      // The sign of c * x + k, and whether it is 0, do not change from |k| + 1 on.
      val v = number(n)
      Fact(Vector(v), Map(v -> (k.abs + 1)), r => test(c * r(v).asInstanceOf[Int] + k)).reduced

    private def conjuncts(e: B): List[B] = e match
      case And(x, y) => conjuncts(x) ++ conjuncts(y)
      case _         => List(e)
    private def disjuncts(e: B): List[B] = e match
      case Or(x, y) => disjuncts(x) ++ disjuncts(y)
      case _        => List(e)

    def write(accept: B): (String, String) =
      /** label -> score, for a value of a variable; "_" for a count. */
      val scores = mutable.LinkedHashMap.empty[Variable, mutable.HashMap[(Any, String), Int]]
      def score(v: Variable, x: Any, label: String, s: Int) =
        val m = scores.getOrElseUpdate(v, mutable.HashMap.empty)
        m((x, label)) = m.getOrElse((x, label), 0) + s
      def always(label: String, s: Int) = word.values.foreach(score(word, _, label, s))
      val labels = mutable.ListBuffer("F", "T")
      val (finite, linear) = conjuncts(accept).partition(inner)
      // T has 1 and F has 2 for each fact that does not hold; or F has 1 and T has 2 for each of several alternatives.
      val either = if linear.isEmpty && finite.length == 1 then disjuncts(finite.head) else Nil
      val (all, loser, winner) = if either.length > 1 then (either, "T", "F") else (finite, "F", "T")
      always(winner, 1)
      for e <- all do
        val x = fact(e)
        val y = if x.of.length == 1 && !x.of.head.number then x else if x.of.isEmpty then Fact(Vector(word), Map.empty, x.f) else isOne(table(x))
        for a <- y.of.head.values if y.f(Map(y.of.head -> a)) == (loser == "T") do score(y.of.head, a, loser, 2)
      // sum + k <= 0: the label gets twice the sum, which is more than 1 if and only if it is positive.
      def atMost(ts: List[(Int, N)], k: Int) =
        val label = s"F${labels.length - 1}"
        labels += label
        for (c, n) <- ts do score(number(n), "_", label, 2 * c)
        always(label, 2 * k)
      linear.foreach {
        case Cmp(ts, k, equal) => atMost(ts, k); if equal then atMost(ts.map((c, n) => (-c, n)), -k)
        case e                 => throw IllegalStateException(s"not a conjunct of a Transformer Program: $e") }
      val weights = (s"feature,value,${labels.mkString(",")}" :: (for (v, m) <- scores.toList; x <- if v.number then Vector("_") else v.values yield
        s"${v.name},$x,${labels.map(l => m.getOrElse((x, l), 0)).mkString(",")}")).mkString("", "\n", "\n")
      val sums = scores.keys.map(v => s"${if v.number then "by_size" else "by_value"}(weights, \"${v.name}\", ${v.name})").mkString(", ")
      val program = "# A Transformer Program learned by RASPV. It accepts a word if its last letter gets the label T.\n" + Helpers.causal +
        s"""
           |
           |def run(tokens):
           |    weights = read_weights("${name}_weights.csv")
           |    ones = [1] * len(tokens)
           |${lines.map("    " + _).mkString("\n")}
           |    return choose_labels(weights, $sums)
           |
           |
           |if __name__ == "__main__":
           |    import os
           |    import sys
           |    os.chdir(os.path.dirname(os.path.abspath(__file__)))
           |    for argument in sys.argv[1:]:
           |        print(argument, run(["$Bos", *argument])[-1])
           |""".stripMargin
      (program, weights)
