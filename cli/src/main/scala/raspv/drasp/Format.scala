package raspv.drasp

import scala.collection.immutable.ListMap
import raspv.util.Json

/** The text rendering of a D-RASP program, one operation per line. */
object Render:
  def program(p: Program): String =
    val kinds = p.kinds
    val st = Program.stats(p)
    val sb = StringBuilder()
    val origin = if p.source.isEmpty then "" else s" translated from ${p.source} by RASPV"
    sb ++= s"# D-RASP program (Huang et al. 2026)$origin\n"
    sb ++= s"# ${Program.count(st.operations, "operation")} (${st.selects} select, ${st.aggregates} aggregate, " +
      s"${st.elementWise} element_wise_op), ${st.layers} attention layer${if st.layers == 1 then "" else "s"}, " +
      s"width ${st.width}${if st.usesPos then "" else ", no positional variable"}\n"
    sb ++= s"token in {${p.tokens.mkString(", ")}}\n"
    if st.usesPos then sb ++= s"pos in {0, ..., ${p.positions - 1}}   # position; 0 is BOS\n"
    val pad = p.ops.map(op => Program.nameOf(op).length).maxOption.getOrElse(0)
    for op <- p.ops do sb ++= line(op, p, kinds, pad) += '\n'
    p.next match
      case None if p.symbols.isDefined =>
        val s = p.symbols.get
        val terms = s.terms.zipWithIndex.map((t, k) => s"project(${t.input}, op=P${k + 1})") :+ "project(op=bias)"
        sb ++= s"logits = ${terms.mkString(" + ")}   # columns ${s.outputs.mkString(", ")}\n"
        sb ++= "# The output at a position is the symbol with the largest logit; a tie gives no output.\n"
        for (t, k) <- s.terms.zipWithIndex do
          sb ++= s"#   P${k + 1}: rows ${rows(t.input, p, kinds)}\n"
          for (row, r) <- t.matrix.zipWithIndex do sb ++= s"#     ${rowLabel(t.input, r, p, kinds)}: ${vector(row)}\n"
        sb ++= s"#   bias: ${vector(s.bias)}\n"
      case None =>
        sb ++= s"output = project(${p.output}, op=[log 4]) + project(op=[log 1/2])   " +
          s"# accept iff ${p.output} > 1/2 at the last position\n"
      case Some(nx) =>
        val terms = nx.terms.zipWithIndex.map((t, k) => s"project(${t.input}, op=P${k + 1})") :+ "project(op=bias)"
        sb ++= s"logits = ${terms.mkString(" + ")}   # columns ${nx.outputs.mkString(", ")}\n"
        sb ++= s"# The symbols with a positive logit may come next; accept iff every letter may come after its " +
          s"prefix and ${nx.end} after the word.\n"
        for (t, k) <- nx.terms.zipWithIndex do
          sb ++= s"#   P${k + 1}: rows ${rows(t.input, p, kinds)}\n"
          for (row, r) <- t.matrix.zipWithIndex do sb ++= s"#     ${rowLabel(t.input, r, p, kinds)}: ${vector(row)}\n"
        sb ++= s"#   bias: ${vector(nx.bias)}\n"
    sb.toString

  /** Rationals whose denominator divides a power of 10 as decimals, others as fractions. */
  def decimal(x: Rat): String =
    var d = x.den
    var digits = 0
    while d % 10 == 0 do { d /= 10; digits += 1 }
    var (twos, fives) = (0, 0)
    while d % 2 == 0 do { d /= 2; twos += 1 }
    while d % 5 == 0 do { d /= 5; fives += 1 }
    if d != 1 then x.toString
    else
      val places = digits + (twos max fives)
      java.math.BigDecimal(x.num.bigInteger).divide(java.math.BigDecimal(x.den.bigInteger),
        java.math.MathContext.UNLIMITED).setScale(places).toPlainString

  def vector(xs: Seq[Rat]): String = xs.map(decimal).mkString("[", ", ", "]")

  private def rows(v: String, p: Program, kinds: Map[String, Kind]): String =
    kinds(v) match
      case Kind.Categorical(size) => s"by the value of $v (${(0 until size).map(label(v, _, p)).mkString(", ")})"
      case Kind.Numerical(w)      => s"by the coordinate of $v (0..${w - 1})"

  private def rowLabel(v: String, r: Int, p: Program, kinds: Map[String, Kind]): String =
    kinds(v) match
      case Kind.Categorical(_) => label(v, r, p)
      case Kind.Numerical(_)   => s"$v[$r]"

  def line(op: Op, p: Program, kinds: Map[String, Kind], pad: Int = 0): String =
    val n = Program.nameOf(op)
    n + " " * (pad - n.length) + " = " + body(op, p, kinds)

  private def body(op: Op, p: Program, kinds: Map[String, Kind]): String = op match
    case Op.ElementWise(n, inputs, out) =>
      val body = out match
        case Output.Numerical(List(Part.Scalar(NExpr.Ind(b)))) => s"[${bool(b, p, kinds)}]"
        case Output.Numerical(List(Part.Scalar(e)))            => num(e, p, kinds, 0)
        case Output.Numerical(parts) =>
          parts.map {
            case Part.Scalar(NExpr.Ind(BExpr.Bit(v))) => v
            case Part.Scalar(e) => num(e, p, kinds, 0)
            case Part.Copy(v) =>
              kinds(v) match
                case Kind.Categorical(_) => s"onehot($v)"
                case Kind.Numerical(w)   => s"$v[0..${w - 1}]"
          }.mkString("(", ", ", ")")
        case Output.OneHot(size, index) => s"onehot(${num(index, p, kinds, 0)}) over $size values"
      s"element_wise_op(${inputs.mkString(", ")}) : $body"
    case Op.Select(n, q, k, b: Logits.Bilinear) =>
      val parts = b.matrix.map(_ => "q^T A k").toList ++ b.keyBias.map(_ => "b^T k").toList
      val form = if parts.isEmpty then "0" else parts.mkString(" + ")
      val tables = b.matrix.map(m => s"A = ${m.map(vector).mkString("[", ", ", "]")}").toList ++
        b.keyBias.map(v => s"b = ${vector(v)}").toList
      val query = if b.matrix.isEmpty then s"k=$k" else s"q=$q, k=$k"
      s"select($query) : logit ${decimal(b.scale)} ($form), weight exp(logit) to ${b.digits} digits" +
        (if tables.isEmpty then "" else s"; ${tables.mkString("; ")}")
    case Op.Select(n, q, k, logits) =>
      val body = logits match
        case Logits.Bilinear(_, _, _, _) => ""
        case Logits.Shift(d) => s"0 if k = max(0, q - $d), -inf otherwise"
        case a: Logits.Attention =>
          val (left, qb, kb, s) = (a.leftmost, a.queryBits, a.keyBits, a.score)
          val where = s match
            case Score.Const(true) => "k < q"
            case _                 => s"k < q and ${score(s, qb, kb, 1)}"
          def codes(side: String, bits: List[String], byToken: Map[String, Set[Int]]) =
            if bits.isEmpty then Nil
            else
              val stored = bits.filterNot(byToken.contains)
              val token =
                if byToken.isEmpty then Nil
                else List(s"the token (for ${bits.filter(byToken.contains).mkString(", ")})")
              val held = if stored.isEmpty then Nil else List(s"(${stored.mkString(", ")})")
              List(s"$side codes ${(token ++ held).mkString(", ")} and its position")
          val notes = (List("q, k: query and key positions") ++ codes("the query", qb, a.queryByToken) ++
            codes("the key", kb, a.keyByToken)).mkString("; ")
          if left then s"logit -(k+1) log 2 where $where, -(q+1) log 2 where k = q, -inf elsewhere   # leftmost; $notes"
          else s"logit (k+1) log 2 where $where, 0 where k = q, -inf elsewhere   # rightmost; $notes"
      s"select($q, $k) : $body"
    case Op.Aggregate(n, sels, v) =>
      s"aggregate(${if sels.isEmpty then "uniform" else sels.mkString(" + ")}, $v)"

  private def label(v: String, k: Int, p: Program): String =
    if v == Program.Token then p.tokens(k) else k.toString

  def num(e: NExpr, p: Program, kinds: Map[String, Kind], prec: Int): String =
    val (text, own) = e match
      case NExpr.Const(x) => (x.toString, if x.signum < 0 || !x.isInteger then 1 else 3)
      case NExpr.Coord(v, c) =>
        (if c == 0 && kinds.get(v).exists(_.dim == 1) then v else s"$v[$c]", 3)
      case NExpr.CoordAt(v, b, i) => (s"$v[${if b == 0 then "" else s"$b + "}${num(i, p, kinds, 0)}]", 3)
      case NExpr.Index(v) => (v, 3)
      case NExpr.Sum(Nil) => ("0", 3)
      case NExpr.Sum(t :: ts) =>
        val rest = ts.map {
          case NExpr.Scale(f, x) if f.signum < 0 =>
            val g = -f
            " - " + (if g == Rat.One then num(x, p, kinds, 1) else s"$g*${num(x, p, kinds, 2)}")
          case NExpr.Const(x) if x.signum < 0 => s" - ${-x}"
          case x => " + " + num(x, p, kinds, 1)
        }
        (num(t, p, kinds, 1) + rest.mkString, 0)
      case NExpr.Scale(f, x) =>
        if f == -Rat.One then (s"-${num(x, p, kinds, 2)}", 1) else (s"$f*${num(x, p, kinds, 2)}", 1)
      case NExpr.Ind(b) => (s"[${bool(b, p, kinds)}]", 3)
    if own < prec then s"($text)" else text

  def bool(b: BExpr, p: Program, kinds: Map[String, Kind], prec: Int = 0): String =
    val (text, own) = b match
      case BExpr.Const(x)     => (x.toString, 3)
      case BExpr.Is(v, k)     => (s"$v = ${label(v, k, p)}", 2)
      case BExpr.Bit(v)       => (v, 3)
      case BExpr.Ge(l, r)     => (s"${num(l, p, kinds, 1)} >= ${num(r, p, kinds, 1)}", 2)
      case BExpr.Eq(l, r)     => (s"${num(l, p, kinds, 1)} = ${num(r, p, kinds, 1)}", 2)
      case BExpr.Mod(x, m, r) => (s"${num(x, p, kinds, 1)} mod $m = $r", 2)
      case BExpr.Not(BExpr.Is(v, k)) => (s"$v != ${label(v, k, p)}", 2)
      case BExpr.Not(BExpr.Ge(l, r)) => (s"${num(l, p, kinds, 1)} < ${num(r, p, kinds, 1)}", 2)
      case BExpr.Not(x)       => (s"not ${bool(x, p, kinds, 3)}", 2)
      case BExpr.And(Nil)     => ("true", 3)
      case BExpr.Or(Nil)      => ("false", 3)
      case BExpr.And(xs) =>
        val parts = allNonNegative(xs, kinds).map {
          case Left(v)  => s"min($v) >= 0"
          case Right(x) => bool(x, p, kinds, 2)
        }
        (parts.mkString(" and "), 1)
      case BExpr.Or(xs)       => (xs.map(bool(_, p, kinds, 1)).mkString(" or "), 0)
    if own < prec then s"($text)" else text

  /** Groups the tests v[0] >= 0, ..., v[w-1] >= 0 on all coordinates of a vector v
    * into one entry Left(v), rendered as min(v) >= 0. */
  private def allNonNegative(xs: List[BExpr], kinds: Map[String, Kind]): List[Either[String, BExpr]] =
    def test(x: BExpr): Option[(String, Int)] = x match
      case BExpr.Ge(NExpr.Coord(v, k), NExpr.Const(z)) if z == Rat.Zero => Some((v, k))
      case _                                                          => None
    val full = xs.flatMap(test).groupBy(_._1).collect {
      case (v, cs) if (kinds.get(v) match
            case Some(Kind.Numerical(w)) => w >= 2 && cs.map(_._2).toSet == (0 until w).toSet
            case _                       => false) => v
    }.toSet
    val seen = scala.collection.mutable.Set.empty[String]
    xs.flatMap { x =>
      test(x) match
        case Some((v, _)) if full(v) => if seen.add(v) then List(Left(v)) else Nil
        case _                       => List(Right(x))
    }

  def score(s: Score, qb: List[String], kb: List[String], prec: Int): String =
    val (text, own) = s match
      case Score.Const(x)    => (x.toString, 3)
      case Score.QueryBit(c) => (s"${qb.lift(c).getOrElse(s"bit$c")}@q", 3)
      case Score.KeyBit(c)   => (s"${kb.lift(c).getOrElse(s"bit$c")}@k", 3)
      case Score.Not(x)      => (s"not ${score(x, qb, kb, 3)}", 2)
      case Score.And(Nil)    => ("true", 3)
      case Score.Or(Nil)     => ("false", 3)
      case Score.And(xs)     => (xs.map(score(_, qb, kb, 2)).mkString(" and "), 1)
      case Score.Or(xs)      => (xs.map(score(_, qb, kb, 1)).mkString(" or "), 0)
    if own < prec then s"($text)" else text

/** D-RASP programs as JSON (one operation per line), and back. */
object Codec:
  import Json.{Arr, Bool, Obj, Str}

  val Format = "D-RASP"
  val Version = 1

  private def fail(message: String): Nothing = throw DraspError(s"D-RASP JSON: $message")
  private def o(fields: (String, Json)*): Json = Obj(ListMap(fields*))
  private def n(i: Int): Json = Json.num(i.toLong)
  private def r(x: Rat): Json = Str(x.toString)

  def num(e: NExpr): Json = e match
    case NExpr.Const(x)         => o("const" -> r(x))
    case NExpr.Coord(v, c)      => o("coord" -> Str(v), "at" -> n(c))
    case NExpr.CoordAt(v, b, i) => o("coord" -> Str(v), "at" -> n(b), "plus" -> num(i))
    case NExpr.Index(v)         => o("index" -> Str(v))
    case NExpr.Sum(ts)          => o("sum" -> Arr(ts.map(num)))
    case NExpr.Scale(f, x)      => o("scale" -> r(f), "arg" -> num(x))
    case NExpr.Ind(b)           => o("ind" -> bool(b))

  def bool(b: BExpr): Json = b match
    case BExpr.Const(x)     => Bool(x)
    case BExpr.Is(v, k)     => o("is" -> Str(v), "value" -> n(k))
    case BExpr.Bit(v)       => o("bit" -> Str(v))
    case BExpr.Ge(l, rr)    => o("ge" -> Arr(List(num(l), num(rr))))
    case BExpr.Eq(l, rr)    => o("eq" -> Arr(List(num(l), num(rr))))
    case BExpr.Mod(x, m, k) => o("mod" -> num(x), "modulus" -> n(m), "residue" -> n(k))
    case BExpr.Not(x)       => o("not" -> bool(x))
    case BExpr.And(xs)      => o("and" -> Arr(xs.map(bool)))
    case BExpr.Or(xs)       => o("or" -> Arr(xs.map(bool)))

  def score(s: Score): Json = s match
    case Score.Const(x)    => Bool(x)
    case Score.QueryBit(c) => o("query_bit" -> n(c))
    case Score.KeyBit(c)   => o("key_bit" -> n(c))
    case Score.Not(x)      => o("not" -> score(x))
    case Score.And(xs)     => o("and" -> Arr(xs.map(score)))
    case Score.Or(xs)      => o("or" -> Arr(xs.map(score)))

  private def d(x: Rat): Json = Str(Render.decimal(x))
  private def vec(xs: Seq[Rat]): Json = Arr(xs.map(d).toList)
  private def mat(m: Seq[Seq[Rat]]): Json = Arr(m.map(vec).toList)

  def op(x: Op): Json = x match
    case Op.Select(name, q, k, b: Logits.Bilinear) =>
      val fields = b.matrix.map(m => "matrix" -> mat(m)).toList ++ b.keyBias.map(v => "key_bias" -> vec(v)).toList ++
        List("scale" -> d(b.scale), "digits" -> n(b.digits))
      o("select" -> Str(name), "query" -> Str(q), "key" -> Str(k), "logits" -> o("bilinear" -> o(fields*)))
    case Op.ElementWise(name, inputs, output) =>
      val out = output match
        case Output.Numerical(parts) =>
          o("vector" -> Arr(parts.map {
            case Part.Scalar(e) => num(e)
            case Part.Copy(v)   => o("copy" -> Str(v))
          }))
        case Output.OneHot(size, index) => o("one_hot" -> n(size), "index" -> num(index))
      o("element_wise_op" -> Str(name), "inputs" -> Json.strs(inputs), "output" -> out)
    case Op.Select(name, q, k, logits) =>
      val l = logits match
        case Logits.Shift(d) => o("shift" -> n(d))
        case _: Logits.Bilinear => o()
        case a: Logits.Attention =>
          def table(byToken: Map[String, Set[Int]]) =
            Json.obj(byToken.toList.sortBy(_._1).map((b, ts) => b -> Arr(ts.toList.sorted.map(n(_))))*)
          val codes = (if a.queryByToken.isEmpty then Nil else List("query_by_token" -> table(a.queryByToken))) ++
            (if a.keyByToken.isEmpty then Nil else List("key_by_token" -> table(a.keyByToken)))
          o((List("attention" -> Str(if a.leftmost then "leftmost" else "rightmost"),
            "query_bits" -> Json.strs(a.queryBits), "key_bits" -> Json.strs(a.keyBits),
            "score" -> score(a.score)) ++ codes)*)
      o("select" -> Str(name), "query" -> Str(q), "key" -> Str(k), "logits" -> l)
    case Op.Aggregate(name, sels, v) =>
      o("aggregate" -> Str(name), "selectors" -> Json.strs(sels), "value" -> Str(v))

  /** The program as JSON text with one operation per line. */
  def write(p: Program): String =
    val head = List("format" -> Str(Format), "version" -> n(Version), "source" -> Str(p.source),
      "alphabet" -> Json.strs(p.alphabet), "positions" -> n(p.positions), "output" -> Str(p.output)) ++
      p.next.map(nx => "next" -> o("outputs" -> Json.strs(nx.outputs), "end" -> Str(nx.end),
        "terms" -> Arr(nx.terms.map(t => o("input" -> Str(t.input), "matrix" -> mat(t.matrix)))),
        "bias" -> vec(nx.bias))).toList ++
      p.symbols.map(s => "symbols" -> o("outputs" -> Json.strs(s.outputs),
        "terms" -> Arr(s.terms.map(t => o("input" -> Str(t.input), "matrix" -> mat(t.matrix)))),
        "bias" -> vec(s.bias))).toList
    val fields = head.map((k, v) => s"  ${Json.dumps(Str(k))}: ${Json.dumps(v)}")
    val ops = p.ops.map(x => "    " + Json.dumps(op(x)))
    (fields :+ s"  \"ops\": [\n${ops.mkString(",\n")}\n  ]").mkString("{\n", ",\n", "\n}\n")

  private def field(j: Json, key: String): Json = j.get(key).getOrElse(fail(s"missing '$key' in ${Json.dumps(j)}"))
  private def int(j: Json): Int = j match
    case Json.Int(v) if v.isValidInt => v.toInt
    case _ => fail(s"expected an integer, got ${Json.dumps(j)}")
  private def rat(j: Json): Rat = j match
    case Str(s)       => Rat.parse(s)
    case Json.Int(v)  => Rat.int(v)
    // A JSON number with a fraction: the decimal it was written as (the shortest that gives the double).
    case Json.Float(v) if !v.isNaN && !v.isInfinite => Rat.decimal(java.math.BigDecimal(java.lang.Double.toString(v)))
    case _            => fail(s"expected a rational number, got ${Json.dumps(j)}")
  private def has(j: Json, key: String): Boolean = j.get(key).isDefined
  private def rats(j: Json): Vector[Rat] = j.arr.map(rat).toVector
  private def matrix(j: Json): Vector[Vector[Rat]] = j.arr.map(rats).toVector

  def readNum(j: Json): NExpr =
    if has(j, "const") then NExpr.Const(rat(field(j, "const")))
    else if has(j, "coord") then
      if has(j, "plus") then NExpr.CoordAt(field(j, "coord").str, int(field(j, "at")), readNum(field(j, "plus")))
      else NExpr.Coord(field(j, "coord").str, int(field(j, "at")))
    else if has(j, "index") then NExpr.Index(field(j, "index").str)
    else if has(j, "sum") then NExpr.Sum(field(j, "sum").arr.map(readNum))
    else if has(j, "scale") then NExpr.Scale(rat(field(j, "scale")), readNum(field(j, "arg")))
    else if has(j, "ind") then NExpr.Ind(readBool(field(j, "ind")))
    else fail(s"not a numerical expression: ${Json.dumps(j)}")

  def readBool(j: Json): BExpr = j match
    case Bool(x) => BExpr.Const(x)
    case _ =>
      if has(j, "is") then BExpr.Is(field(j, "is").str, int(field(j, "value")))
      else if has(j, "bit") then BExpr.Bit(field(j, "bit").str)
      else if has(j, "ge") then field(j, "ge").arr match
        case List(l, rr) => BExpr.Ge(readNum(l), readNum(rr))
        case _ => fail("ge takes two arguments")
      else if has(j, "eq") then field(j, "eq").arr match
        case List(l, rr) => BExpr.Eq(readNum(l), readNum(rr))
        case _ => fail("eq takes two arguments")
      else if has(j, "mod") then
        BExpr.Mod(readNum(field(j, "mod")), int(field(j, "modulus")), int(field(j, "residue")))
      else if has(j, "not") then BExpr.Not(readBool(field(j, "not")))
      else if has(j, "and") then BExpr.And(field(j, "and").arr.map(readBool))
      else if has(j, "or") then BExpr.Or(field(j, "or").arr.map(readBool))
      else fail(s"not a Boolean expression: ${Json.dumps(j)}")

  def readScore(j: Json): Score = j match
    case Bool(x) => Score.Const(x)
    case _ =>
      if has(j, "query_bit") then Score.QueryBit(int(field(j, "query_bit")))
      else if has(j, "key_bit") then Score.KeyBit(int(field(j, "key_bit")))
      else if has(j, "not") then Score.Not(readScore(field(j, "not")))
      else if has(j, "and") then Score.And(field(j, "and").arr.map(readScore))
      else if has(j, "or") then Score.Or(field(j, "or").arr.map(readScore))
      else fail(s"not a score: ${Json.dumps(j)}")

  def readOp(j: Json): Op =
    def strs(key: String) = field(j, key).arr.map(_.str)
    if has(j, "element_wise_op") then
      val out = field(j, "output")
      val output =
        if has(out, "vector") then
          Output.Numerical(field(out, "vector").arr.map(x => if has(x, "copy") then Part.Copy(field(x, "copy").str)
            else Part.Scalar(readNum(x))))
        else if has(out, "one_hot") then Output.OneHot(int(field(out, "one_hot")), readNum(field(out, "index")))
        else fail(s"not an output: ${Json.dumps(out)}")
      Op.ElementWise(field(j, "element_wise_op").str, strs("inputs"), output)
    else if has(j, "select") then
      val l = field(j, "logits")
      val logits =
        if has(l, "shift") then Logits.Shift(int(field(l, "shift")))
        else if has(l, "bilinear") then
          val b = field(l, "bilinear")
          Logits.Bilinear(b.get("matrix").map(matrix), b.get("key_bias").map(rats), rat(field(b, "scale")),
            b.get("digits").map(int).getOrElse(Logits.Digits))
        else if has(l, "attention") then
          val left = field(l, "attention").str match
            case "leftmost"  => true
            case "rightmost" => false
            case other       => fail(s"unknown attention '$other'")
          def table(key: String): Map[String, Set[Int]] =
            l.get(key).fold(Map.empty[String, Set[Int]])(_.obj.toMap.map((b, ts) => b -> ts.arr.map(int).toSet))
          Logits.Attention(left, field(l, "query_bits").arr.map(_.str), field(l, "key_bits").arr.map(_.str),
            readScore(field(l, "score")), table("query_by_token"), table("key_by_token"))
        else fail(s"unknown logits: ${Json.dumps(l)}")
      // A selector that reads only the key may leave out the query.
      val key = field(j, "key").str
      Op.Select(field(j, "select").str, j.get("query").map(_.str).getOrElse(key), key, logits)
    else if has(j, "aggregate") then Op.Aggregate(field(j, "aggregate").str, strs("selectors"), field(j, "value").str)
    else fail(s"not an operation: ${Json.dumps(j)}")

  def read(text: String): Program =
    val j = Json.parse(text)
    if j.get("format").map(_.str) != Some(Format) then fail("not a D-RASP program")
    if int(field(j, "version")) != Version then fail(s"unsupported version ${Json.dumps(field(j, "version"))}")
    val next = j.get("next").map { x =>
      NextSymbol(field(x, "outputs").arr.map(_.str), field(x, "end").str,
        field(x, "terms").arr.map(t => Projection(field(t, "input").str, matrix(field(t, "matrix")))), rats(field(x, "bias")))
    }
    val symbols = j.get("symbols").map { x =>
      SymbolOutput(field(x, "outputs").arr.map(_.str),
        field(x, "terms").arr.map(t => Projection(field(t, "input").str, matrix(field(t, "matrix")))), rats(field(x, "bias")))
    }
    val p = Program(field(j, "alphabet").arr.map(_.str), int(field(j, "positions")), field(j, "ops").arr.map(readOp),
      j.get("output").map(_.str).getOrElse(""), j.get("source").map(_.str).getOrElse(""), next, symbols)
    p.kinds // validate
    p
