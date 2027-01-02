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

  /** SHA-256 of a piece of a program, by its words (MiniPython.words). */
  def digest(definition: String): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(MiniPython.words(definition + "\n").getBytes("UTF-8"))
      .map(b => f"$b%02x").mkString

  /** The function definitions of a text, whose other lines may only be imports and comments. */
  private def definitions(text: String): List[String] =
    val blocks = text.split("\n(?=def )").toList
    val (defs, other) = (if blocks.head.startsWith("def ") then blocks else blocks.tail, if blocks.head.startsWith("def ") then "" else blocks.head)
    other.linesIterator.find(l => l.nonEmpty && !List("#", "import ", "from ").exists(l.startsWith)).foreach(l =>
      throw VariantError(s"unexpected statement before run(tokens): $l"))
    defs.map(_.stripTrailing)

  /** The helper functions that a program may define. All must come from the same group: the published ones, of which we
    * keep the digests only, or ours; for attention to the positions so far, or to all positions. */
  private final case class Helper(digests: Set[String], ahead: Boolean)
  private val Aggregates = Set("381eae229b45454eee0470989ec5df3b2e0fa94b2c1e65fe8bb4360aff8089a3", // aggregate
    "afc050cdafa95d9994f03374549e45345b2560435cba9e09621ecd629018b0d6") // aggregate_sum
  private val Groups = List(
    Helper(Aggregates ++ Set("ab1e5b9f4e1fd3dc84e4659859bda40dffdd7b3b9087dc4f5268d665b9f67cfa", // select_closest
      "9744dfcd5622141beb509850b45be251697d7cbcadfe7aa94b1ecf996196022b"), false),
    Helper(Aggregates ++ Set("749f1e9558247f76d28bdb748672682cd82ce494dcb7069ab437ba4948630603",
      "f5930efd4ab6002d445d4bcc1301325cbbafdc15d878ac6431a053e99ddf8742"), true),
    Helper(definitions(Helpers.causal).map(digest).toSet, false),
    Helper(definitions(Helpers.ahead).map(digest).toSet, true))
  /** The end of a published run(tokens), from the sum of the score tables on: the label with the largest sum. */
  private val Tail = "d6d1b6a0d463117b4a26899a94596b285e96136fe2f1a14575722a4158f3d391"
  def tail(lines: List[String]): String = digest(lines.dropWhile(!_.startsWith("    logits =")).mkString("\n"))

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

  /** The label at every position, for words of every length: the attention must see only earlier positions. */
  def everyLength(path: Path): CoreSequence =
    val (run, ahead) = body(Files.readString(path))
    if ahead then throw VariantError("the attention of this program sees later positions")
    Reader(Weights.parse(table(path, None)), "").labels(run)

  /** The function run(tokens), and whether its attention sees later positions. */
  private def body(source: String): (Stmt.Def, Boolean) =
    val text = source.replace("\r\n", "\n")
    val start = text.indexOf("\ndef run(tokens):")
    if start < 0 then throw VariantError("no function run(tokens)")
    val found = definitions(text.substring(0, start)).map(d => d -> digest(d))
    found.find((_, h) => !Groups.exists(_.digests(h))).foreach((d, _) =>
      throw VariantError(s"unknown helper function: ${d.linesIterator.next()}"))
    val ahead = Groups.filter(g => found.forall((_, h) => g.digests(h))) match
      case g :: _ => g.ahead
      case Nil    => throw VariantError("the helper functions do not belong together")
    // The function body ends at the next line that starts in column 0.
    val body = text.substring(start + 1).linesIterator.toList
    val end = body.indexWhere(l => l.nonEmpty && !l.head.isWhitespace, 1)
    val lines = if end < 0 then body else body.take(end)
    if lines.exists(_.startsWith("    logits =")) && tail(lines) != Tail then
      throw VariantError("the end of run(tokens), from the logits on, is not that of the published programs")
    MiniPython.parse(lines.mkString("\n") + "\n") match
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
      // What follows the logits has been recognised as a whole (Tail).
      val end = run.body.indexWhere { case Stmt.Assign(Expr.Name("logits"), _, _) => true; case _ => false }
      (if end < 0 then run.body else run.body.take(end)).foreach(statement)
      if slots == 0 && features.values.exists(_.name == "positions") then
        throw VariantError("the weights file has no scores for the positions that the program scores")
      if end < 0 && !run.body.lastOption.exists(_.isInstanceOf[Stmt.Return]) then throw VariantError("run(tokens) returns no labels")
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
      scoresAtBos()
      core(wins(label))

    /** Every label, and the bit that it is the one of this position. */
    def labels(run: Stmt.Def): CoreSequence =
      execute(run)
      scoresAtBos()
      val bits = weights.labels.indices.toList.map(l => weights.labels(l) -> wins(l))
      CoreSequence(core(Vec.const(0L)), Outputs.OfLabels(bits))

    /** At BOS the published code looks up the scores too, and the values there do not depend on the word. */
    private def scoresAtBos(): Unit =
      if slots == 0 then
        for f <- features.values do
          weight(f.name, if f.numeric then "_" else Interpreter(Program(Nil, Some(Bos), None, f.vec)).run(Nil).at(f.vec, 0).toString)

    /** Does this label have the largest sum? argmax returns the first largest label. */
    private def wins(label: Int): Vec =
      val beats = weights.labels.indices.filter(_ != label).map { other =>
        val gap = difference(other, label)
        if other < label then Vec.Linear(List(1L -> gap), 1) else gap
      }.map(g => Vec.Compare(g, false))
      Vec.MapV(beats.toList, xs => if xs.forall(_ != 0L) then 1L else 0L)

    private def core(accept: Vec): Program =
      if symbols.isEmpty then throw VariantError("the weights file has no row for an input symbol")
      if symbols.length > 26 then throw VariantError("more than 26 input symbols")
      // Without scores for positions the program reads words of every length.
      val length = Option.when(slots > 0)(slots - 1)
      Program(symbols.zipWithIndex.map((s, i) => (s: Value) -> ('a' + i).toChar.toString), Some(Bos), length, accept)

    /** The scores of a value. Without a row the published code stops with a KeyError. With scores for positions the
      * translation may ask for values that no word gives, and these get the score 0; without them it is refused. */
    private def weight(f: String, v: String): Vector[Long] =
      if weights.repeated((f, v)) then throw VariantError(s"two weights for the value $v of $f")
      weights.rows.getOrElse((f, v),
        if slots > 0 then Vector.fill(weights.labels.length)(0L) else throw VariantError(s"no weight for the value $v of $f"))

    /** score(other) - score(label), scaled by 10^digits. */
    private def difference(other: Int, label: Int): Vec =
      def gap(f: String, v: String): Long = { val w = weight(f, v); w(other) - w(label) }
      Vec.Linear(features.values.toList.map { f =>
        if f.numeric then gap(f.name, "_") -> f.vec
        else 1L -> Vec.MapV(List(f.vec), xs => gap(f.name, xs.head.toString))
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
      case Stmt.Return(Expr.Call(Expr.Name("choose_labels"), w :: tables, Nil), _) =>
        tables.foreach {
          case Expr.Call(Expr.Name(f @ ("by_value" | "by_size")), List(`w`, Expr.Str(name), v), Nil) =>
            if features.contains(name) then throw VariantError(s"two score tables for $name")
            features(name) = Feature(name, vector(v), f == "by_size")
          case _ => throw VariantError("expected by_value(...) or by_size(...)")
        }
        summed = features.keySet.toSet
      case Stmt.Nothing => ()
      case _ => throw VariantError("unexpected statement in run(tokens)")

    private def assign(n: String, e: Expr): Unit = e match
      case Expr.Call(Expr.Name(f @ ("select_closest" | "select")), List(k, q, Expr.Name(p)), Nil) =>
        val g = env(p)
        val memo = mutable.HashMap.empty[(Value, Value), Boolean]
        final class Predicate extends ((Value, Value) => Boolean), Cutting:
          def apply(x: Value, y: Value) = memo.getOrElseUpdate((x, y), py.truthy(py.call(g, List(x, y))))
          def cuts(known: List[Option[List[Value]]]) = py.cuts(g, known)
        env(n) = Selector(vector(k), vector(q), Predicate(), f == "select_closest")
      case Expr.Call(Expr.Name(f @ ("aggregate" | "aggregate_sum")), List(Expr.Name(s), v), Nil) =>
        val sel = env(s).asInstanceOf[Selector]
        if sel.closest != (f == "aggregate") then throw VariantError("unexpected selector")
        env(n) =
          if sel.closest then Vec.Attend(Pick.Closest, sel.key, sel.query, vector(v), sel.pred, false, None)
          else Vec.Sum(sel.key, sel.query, vector(v), sel.pred)
      case Expr.Call(Expr.Name("list"), List(Expr.Call(Expr.Name("range"), _, _)), Nil) if n == "positions" =>
        env(n) = positions
      // The same in our own programs.
      case Expr.Call(Expr.Name("read_weights"), List(Expr.Str(_)), Nil) => ()
      case Expr.Call(Expr.Name("range"), List(Length), Nil) => env(n) = positions
      case Expr.Binary("*", Expr.Items(List(Expr.Num(one))), Length) if one == 1 => env(n) = Vec.const(1L)
      case Expr.Comprehension(Expr.Num(one), _, _, Nil) if n == "ones" && one == 1 => env(n) = Vec.const(1L)
      case Expr.Comprehension(Expr.Call(Expr.Name(f), args, Nil), target, source, Nil) if args == target.map(Expr.Name(_)) =>
        val vs = source match
          case Expr.Call(Expr.Name("zip"), xs, Nil) => xs.map(vector)
          case x                                    => List(vector(x))
        if vs.length != target.length then throw VariantError("zip of another length")
        val g = env(f)
        final class Lookup extends (List[Value] => Value), Cutting:
          def apply(xs: List[Value]) = py.call(g, xs) match
            case None => throw VariantError(s"the function $f has no value for ${xs.mkString(", ")} and no default")
            case v    => py.value(v)
          def cuts(known: List[Option[List[Value]]]) = py.cuts(g, known)
        env(n) = Vec.MapV(vs, Lookup())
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
      case _ => throw VariantError("unexpected expression")

    private val Length = Expr.Call(Expr.Name("len"), List(Expr.Name("tokens")), Nil)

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
