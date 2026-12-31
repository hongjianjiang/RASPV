package raspv.variants

import java.nio.file.{Files, Path}
import scala.collection.mutable

/** Reads the Python programs that Friedman, Wettig and Chen (Learning
  * Transformer Programs, NeurIPS 2023) extract from trained transformers: the
  * file and the classifier weights beside it (NAME_weights.csv).
  *
  * The program labels every position; here a word is accepted when its last
  * letter gets the label `output`. It reads BOS and at most maxLength letters; a program
  * without scores for positions has no such bound. */
object TransformerPrograms:
  import MiniPython.{Expr, Stmt}

  private final case class Selector(key: Vec, query: Vec, pred: Pred, closest: Boolean)
  private final case class Feature(name: String, vec: Vec, numeric: Boolean)

  private val Bos = "<s>"
  private val Special = Set("<s>", "</s>", "<pad>", "<unk>")

  /** The helper functions as published, for causal programs; a file with other definitions is rejected. */
  private val Causal = List(
    """def select_closest(keys, queries, predicate):
      |    scores = [[False for _ in keys] for _ in queries]
      |    for i, q in enumerate(queries):
      |        matches = [j for j, k in enumerate(keys[: i + 1]) if predicate(q, k)]
      |        if not (any(matches)):
      |            scores[i][0] = True
      |        else:
      |            j = min(matches, key=lambda j: len(matches) if j == i else abs(i - j))
      |            scores[i][j] = True
      |    return scores""".stripMargin,
    """def select(keys, queries, predicate):
      |    return [[predicate(q, k) for k in keys[: i + 1]] for i, q in enumerate(queries)]""".stripMargin,
    """def aggregate(attention, values):
      |    return [[v for a, v in zip(attn, values) if a][0] for attn in attention]""".stripMargin,
    """def aggregate_sum(attention, values):
      |    return [sum([v for a, v in zip(attn, values) if a]) for attn in attention]""".stripMargin)
  /** The same for programs whose attention sees the whole input. */
  private val Ahead = List(
    Causal(0).replace("keys[: i + 1]", "keys"),
    """def select(keys, queries, predicate):
      |    return [[predicate(q, k) for k in keys] for q in queries]""".stripMargin) ++ Causal.drop(2)

  def read(path: Path, output: String, weights: Option[Path] = None): Program =
    parse(Files.readString(path), table(path, weights), output)
  private def table(path: Path, weights: Option[Path]): String =
    val csv = weights.getOrElse(path.resolveSibling(path.getFileName.toString.stripSuffix(".py") + "_weights.csv"))
    if !Files.isRegularFile(csv) then throw VariantError(s"the classifier weights $csv are missing")
    Files.readString(csv)

  /** The program as published: it labels every position, and may look ahead. */
  def readSequence(path: Path): Transducer = parseSequence(Files.readString(path), table(path, None))
  def parseSequence(source: String, csv: String): Transducer =
    val (run, ahead) = body(source)
    Reader(Weights.parse(csv), "").transducer(run, ahead)

  def isTransformerProgram(text: String): Boolean = text.contains("def select_closest(") && text.contains("def run(tokens):")

  def parse(source: String, csv: String, output: String): Program =
    val (run, ahead) = body(source)
    if ahead then throw VariantError("this program labels every position and its attention looks ahead; " +
      "it can only be compared with --outputs sequence")
    Reader(Weights.parse(csv), output).program(run)

  /** The function run(tokens), and whether its attention sees later positions. */
  private def body(source: String): (Stmt.Def, Boolean) =
    val text = source.replace("\r\n", "\n")
    val start = text.indexOf("\ndef run(tokens):")
    if start < 0 then throw VariantError("no function run(tokens)")
    val blocks = text.substring(0, start).split("\n(?=def )").toList.filter(_.startsWith("def ")).map(_.stripTrailing)
    val ahead = blocks.contains(Ahead(0))
    blocks.filterNot((if ahead then Ahead else Causal).contains).foreach(b =>
      throw VariantError(s"unknown helper function: ${b.linesIterator.next()}"))
    // The function body ends at the next line that starts in column 0.
    val body = text.substring(start + 1).linesIterator.toList
    val end = body.indexWhere(l => l.nonEmpty && !l.head.isWhitespace, 1)
    MiniPython.parse((if end < 0 then body else body.take(end)).mkString("\n") + "\n") match
      case List(d: Stmt.Def) => (d, ahead)
      case _                 => throw VariantError("cannot read run(tokens)")

  /** Classifier weights as integers: the decimal numbers of the file times 10^digits. */
  final case class Weights(labels: List[String], rows: Map[(String, String), Vector[Long]], repeated: Set[(String, String)],
      digits: Int)
  object Weights:
    def parse(csv: String): Weights =
      val lines = csv.linesIterator.filter(_.nonEmpty).map(cells).toList
      val head = lines.head
      if head.take(2) != List("feature", "value") then throw VariantError("unexpected header of the weights file")
      val numbers = lines.tail.map(l => (l(0), l(1)) -> l.drop(2).map(BigDecimal(_)))
      if numbers.exists(_._2.length != head.length - 2) then throw VariantError("unexpected row of the weights file")
      val digits = numbers.flatMap(_._2).map(_.bigDecimal.stripTrailingZeros.scale).max max 0
      val scaled = numbers.map((k, xs) => k -> xs.map(x => (x * BigDecimal(10).pow(digits)).toLongExact).toVector)
      // The files repeat rows (feature, _) for unused values; a program must not read them.
      val repeated = scaled.groupBy(_._1).collect { case (k, xs) if xs.length > 1 => k }.toSet
      Weights(head.drop(2), scaled.filterNot((k, _) => repeated(k)).toMap, repeated, digits)

    private def cells(line: String): List[String] =
      val out = mutable.ListBuffer.empty[String]
      val sb = StringBuilder()
      var quoted = false
      var i = 0
      while i < line.length do
        val c = line(i)
        if quoted && c == '"' && i + 1 < line.length && line(i + 1) == '"' then { sb += '"'; i += 1 }
        else if c == '"' then quoted = !quoted
        else if c == ',' && !quoted then { out += sb.toString; sb.clear() }
        else sb += c
        i += 1
      (out += sb.toString).toList

  private final class Reader(weights: Weights, output: String):
    private val py = PythonEvaluator(mutable.HashMap.empty)
    private val env = mutable.HashMap.empty[String, Any]
    private val features = mutable.LinkedHashMap.empty[String, Feature]
    private var summed = Set.empty[String]
    private val tokens = Vec.Token()
    private val positions = Vec.Pos()

    private def execute(run: Stmt.Def): Unit =
      env("tokens") = tokens
      run.body.foreach(statement)
      if slots == 0 && features.values.exists(_.name == "positions") then
        throw VariantError("the weights file has no scores for the positions that the program scores")
      if summed != features.keySet then
        throw VariantError(s"the logits do not add up exactly the score tables: ${(summed ++ features.keySet) -- (summed & features.keySet)}")
    private def symbols: List[String] = weights.rows.keys.collect { case ("tokens", v) if !Special(v) && v != "_" => v }.toList.sorted
    private def slots: Int = weights.rows.keys.count(_._1 == "positions")

    /** The label of every position of the word, which stands between <s> and, if the program has scores for it, </s>. */
    def transducer(run: Stmt.Def, ahead: Boolean): Transducer =
      execute(run)
      val fs = features.values.toVector
      val rows = fs.map { f =>
        weights.rows.collect { case ((f.name, v), w) => v -> w } }
      def row(i: Int, v: String): Vector[Long] =
        if weights.repeated((fs(i).name, v)) then throw VariantError(s"two weights for the value $v of ${fs(i).name}")
        rows(i).getOrElse(v, throw VariantError(s"no weight for the value $v of ${fs(i).name}"))
      val n = weights.labels.length
      val label = Vec.MapV(fs.map(_.vec).toList, { xs =>
        val sums = new Array[Long](n)
        for (x, i) <- xs.zipWithIndex do
          val (w, k) = if fs(i).numeric then (row(i, "_"), Values.num(x)) else (row(i, x.toString), 1L)
          for l <- 0 until n do sums(l) += w(l) * k
        weights.labels(sums.indexOf(sums.max)) // argmax returns the first largest label
      })
      val eos = weights.rows.contains(("tokens", "</s>"))
      val run1 = Interpreter(Program(List((Bos: Value) -> "x"), None, None, label), ahead)
      Transducer(symbols, Option.when(slots > 0)(slots - (if eos then 2 else 1)), w =>
        val r = run1.read((Bos +: w) ++ (if eos then List("</s>") else Nil))
        w.indices.map(i => r.at(label, i + 1).toString).toVector,
        symbols.indices.map(i => ('a' + i).toChar.toString).toList)

    def program(run: Stmt.Def): Program =
      execute(run)
      val label = weights.labels.indexOf(output)
      if label < 0 then throw VariantError(s"no label '$output'; the labels are ${weights.labels.mkString(", ")}")
      // argmax returns the first largest label.
      val wins = weights.labels.indices.filter(_ != label).map { other =>
        val gap = difference(other, label)
        if other < label then Vec.Linear(List(1L -> gap), 1) else gap
      }.map(g => Vec.Compare(g, false))
      val accept = Vec.MapV(wins.toList, xs => if xs.forall(_ != 0L) then 1L else 0L)
      if symbols.length > 26 then throw VariantError("more than 26 input symbols")
      // Without scores for positions the program reads words of every length.
      val length = Option.when(slots > 0)(slots - 1)
      Program(symbols.zipWithIndex.map((s, i) => (s: Value) -> ('a' + i).toChar.toString), Some(Bos), length, accept)

    /** score(other) - score(label), scaled by 10^digits. */
    private def difference(other: Int, label: Int): Vec =
      def weight(f: String, v: String): Long =
        if weights.repeated((f, v)) then throw VariantError(s"two weights for the value $v of $f")
        // A value without a row cannot occur (the program would raise a KeyError).
        weights.rows.get((f, v)).fold(0L)(w => w(other) - w(label))
      Vec.Linear(features.values.toList.map { f =>
        if f.numeric then weight(f.name, "_") -> f.vec
        else 1L -> Vec.MapV(List(f.vec), xs => weight(f.name, xs.head.toString))
      }, 0)

    private def vector(e: Expr): Vec = e match
      case Expr.Name(n) => env.get(n) match
        case Some(v: Vec) => v
        case _            => throw VariantError(s"'$n' is not a vector")
      case _ => throw VariantError("expected the name of a vector")

    private def statement(s: Stmt): Unit = s match
      case d: Stmt.Def => env(d.name) = py.define(d)
      case Stmt.Assign(Expr.Name(n), e, line) =>
        try assign(n, e)
        catch case x: VariantError => throw VariantError(s"$n: ${x.getMessage}")
      // predictions[0] = BOS and [-1] = EOS: only positions that hold these special symbols.
      case Stmt.If(Expr.Compare(Expr.Index(Expr.Name("tokens"), _), List(("==", Expr.Str(t)))), _, Nil, _) if Special(t) => ()
      case Stmt.Return(_, _) | Stmt.Nothing => ()
      case _ => throw VariantError("unexpected statement in run(tokens)")

    private def assign(n: String, e: Expr): Unit = e match
      case Expr.Call(Expr.Name(f @ ("select_closest" | "select")), List(k, q, Expr.Name(p)), Nil) =>
        val g = env(p)
        val memo = mutable.HashMap.empty[(Value, Value), Boolean]
        env(n) = Selector(vector(k), vector(q),
          (x, y) => memo.getOrElseUpdate((x, y), py.truthy(py.call(g, List(x, y)))), f == "select_closest")
      case Expr.Call(Expr.Name(f @ ("aggregate" | "aggregate_sum")), List(Expr.Name(s), v), Nil) =>
        val sel = env(s).asInstanceOf[Selector]
        if sel.closest != (f == "aggregate") then throw VariantError("unexpected selector")
        env(n) =
          if sel.closest then Vec.Attend(Pick.Closest, sel.key, sel.query, vector(v), sel.pred, false, None)
          else Vec.Sum(sel.key, sel.query, vector(v), sel.pred)
      case Expr.Call(Expr.Name("list"), List(Expr.Call(Expr.Name("range"), _, _)), Nil) if n == "positions" =>
        env(n) = positions
      case Expr.Comprehension(Expr.Num(one), _, _, Nil) if n == "ones" && one == 1 => env(n) = Vec.const(1L)
      case Expr.Comprehension(Expr.Call(Expr.Name(f), args, Nil), target, source, Nil) if args == target.map(Expr.Name(_)) =>
        val vs = source match
          case Expr.Call(Expr.Name("zip"), xs, Nil) => xs.map(vector)
          case x                                    => List(vector(x))
        if vs.length != target.length then throw VariantError("zip of another length")
        val g = env(f)
        env(n) = Vec.MapV(vs, xs => py.value(py.call(g, xs)))
      case Table(name, None, source)           => features(n) = Feature(name, vector(source), false)
      case Table(name, Some(factor), source)   =>
        if factor != source then throw VariantError("a score table multiplied by another vector")
        features(n) = Feature(name, vector(source), true)
      case Expr.Call(Expr.Attribute(Expr.Name("pd"), "read_csv"), _, _) if n == "classifier_weights" => ()
      case Expr.Call(Expr.Attribute(Expr.Name("pd"), "concat"), List(Expr.Items(List(Expr.Comprehension(_, _, Expr.Items(xs), Nil)))), Nil)
          if n == "feature_logits" =>
        val names = xs.collect { case Expr.Name(x) => x }
        if names.distinct.length != xs.length then throw VariantError("a repeated score table")
        summed = names.toSet
      case Expr.Call(Expr.Attribute(Expr.Name("pd"), "concat"), List(Expr.Comprehension(_, _, Expr.Items(xs), Nil)), Nil)
          if n == "feature_logits" =>
        val names = xs.collect { case Expr.Name(x) => x }
        if names.distinct.length != xs.length then throw VariantError("a repeated score table")
        summed = names.toSet
      case _ if n == "logits" || n == "classes" || n == "predictions" => ()
      case _ => throw VariantError("unexpected expression")

    /** classifier_weights.loc[[("name", str(v)) for v in xs]], with "_" and .mul(xs, axis=0) for numbers. */
    private object Table:
      def unapply(e: Expr): Option[(String, Option[Expr], Expr)] = e match
        case Expr.Call(Expr.Attribute(Lookup(name, false, xs), "mul"), List(ys), _) => Some((name, Some(ys), xs))
        case Lookup(name, true, xs) => Some((name, None, xs))
        case _ => None
    private object Lookup:
      def unapply(e: Expr): Option[(String, Boolean, Expr)] = e match
        case Expr.Index(Expr.Attribute(Expr.Name("classifier_weights"), "loc"),
              Expr.Comprehension(Expr.Tuple(List(Expr.Str(name), v)), List(x), xs, Nil)) => entry(name, v, x, xs)
        case Expr.Index(Expr.Attribute(Expr.Name("classifier_weights"), "loc"),
              Expr.Items(List(Expr.Comprehension(Expr.Tuple(List(Expr.Str(name), v)), List(x), xs, Nil)))) => entry(name, v, x, xs)
        case _ => None
      private def entry(name: String, v: Expr, x: String, xs: Expr) = v match
        case Expr.Str("_") => Some((name, false, xs))
        case Expr.Call(Expr.Name("str"), List(Expr.Name(`x`)), Nil) => Some((name, true, xs))
        case _ => None
