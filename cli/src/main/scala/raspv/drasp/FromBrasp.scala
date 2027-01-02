package raspv.drasp

import scala.collection.mutable
import raspv.brasp.Brasp
import raspv.brasp.Brasp.{Def, Expr, Position}

/** B-RASP to D-RASP, with RASPV's semantics of B-RASP (raspv.brasp.Brasp:
  * positions 0..n with BOS at 0, the same positions as in D-RASP).
  *
  * Unary operators become element-wise operations. An attention operator with
  * score s and value v becomes five operations. The query reads the one-hot
  * code of (the operators that s reads at i, the position), the key that of
  * (the operators that s reads at j, the position); operators that depend on
  * the symbol only are coded by the token instead when there are more of them
  * than tokens, as the direct circuit prunes its latches. The selector gives the
  * key position k < q the logit (k + 1) log 2 (rightmost) or -(k + 1) log 2
  * (leftmost) where s holds, and the query position itself 0 (rightmost) or
  * -(q + 1) log 2 (leftmost); everything else is -inf. The chosen key then
  * carries more than half of the attention, so the averaged value vector (the
  * operators that v reads at j, and the one-hot position) is decoded with
  * thresholds 1/2: the coordinate of the query's own position is at least 1/2
  * iff no key qualifies (the operator is false), and otherwise the bits of the
  * chosen key are those coordinates that are at least 1/2. This is exact at
  * every precision p >= 1. */
object FromBrasp:
  import FromCrasp.and

  /** With `symbols`, pairs of an output symbol and an operator, the program outputs at every position the symbol
    * whose operator holds (none if no operator or several hold), instead of accepting by program.output. */
  def translate(program: Brasp.Program, positions: Int = 301, symbols: List[(String, String)] = Nil): Program =
    Brasp.validate(program)
    val b = Builder(program.defs.map(Brasp.nameOf))
    val vars = mutable.HashMap.empty[String, String]
    val alphabet = program.alphabet
    val half = NExpr.Const(Rat.Half)
    val tokens = alphabet.length + 1
    // The operators that depend on the symbol only, with the token indices at which they hold.
    val byToken = mutable.HashMap.empty[String, Set[Int]]
    def holdsAt(e: Expr, t: Int): Boolean = e match
      case Expr.Const(x)  => x
      case Expr.Ref(n, _) => byToken(n).contains(t)
      case Expr.Not(x)    => !holdsAt(x, t)
      case Expr.And(xs)   => xs.forall(holdsAt(_, t))
      case Expr.Or(xs)    => xs.exists(holdsAt(_, t))

    def unary(e: Expr): BExpr = e match
      case Expr.Const(x)  => BExpr.Const(x)
      case Expr.Ref(n, _) => BExpr.Bit(vars(n))
      case Expr.Not(x)    => BExpr.Not(unary(x))
      case Expr.And(xs)   => BExpr.And(xs.map(unary))
      case Expr.Or(xs)    => BExpr.Or(xs.map(unary))

    def boolean(name: String, cond: BExpr, extra: List[String] = Nil): String =
      val read = (Program.variables(cond).toList.sorted ++ extra).distinct
      b.add(Op.ElementWise(b.claim(name), if read.isEmpty then List(Program.Token) else read,
        Output.Numerical(List(Part.Scalar(NExpr.Ind(cond))))))

    def names(e: Expr, at: Position): List[String] =
      Brasp.refs(e).filter(_.position == at).map(_.name).distinct

    /** The one-hot code of (bits, position), see Code; the position itself without
      * bits. Returns the variable and the bits (by variable) that the token codes. */
    def feature(base: String, bits: List[String]): (String, Map[String, Set[Int]]) =
      if bits.isEmpty then (Program.Pos, Map.empty)
      else
        val letters = bits.filter(byToken.contains)
        val useToken = letters.nonEmpty && BigInt(tokens) < (BigInt(1) << letters.length)
        val table = if useToken then letters.map(n => vars(n) -> byToken(n)).toMap else Map.empty[String, Set[Int]]
        val stored = bits.filterNot(n => table.contains(vars(n)))
        val size = Code.size(bits.map(vars), table, tokens, positions)
        if size > Int.MaxValue then
          throw Unsupported(s"$base: a one-hot code of ${stored.length} operators and the position would have " +
            s"$size values")
        val unit = if useToken then BigInt(positions) * tokens else BigInt(positions)
        val code = stored.zipWithIndex.map((n, c) =>
          NExpr.Scale(Rat.int(unit << c), NExpr.Ind(BExpr.Bit(vars(n)))))
        val token = if useToken then List(NExpr.Scale(Rat.int(positions), NExpr.Index(Program.Token))) else Nil
        val inputs = (if useToken then List(Program.Token) else Nil) ++ stored.map(vars) :+ Program.Pos
        val v = b.add(Op.ElementWise(b.fresh(base), inputs,
          Output.OneHot(size.toInt, NExpr.Sum(token ++ code :+ NExpr.Index(Program.Pos)))))
        (v, table)

    def score(e: Expr, sq: List[String], sk: List[String]): Score = e match
      case Expr.Const(x)             => Score.Const(x)
      case Expr.Ref(n, Position.I)   => Score.QueryBit(sq.indexOf(n))
      case Expr.Ref(n, Position.J)   => Score.KeyBit(sk.indexOf(n))
      case Expr.Not(x)               => Score.Not(score(x, sq, sk))
      case Expr.And(xs)              => Score.And(xs.map(score(_, sq, sk)))
      case Expr.Or(xs)               => Score.Or(xs.map(score(_, sq, sk)))

    def attention(name: String, leftmost: Boolean, s: Expr, v: Expr): String =
      val (sq, sk, vk) = (names(s, Position.I), names(s, Position.J), names(v, Position.J))
      val (query, queryByToken) = feature(s"${name}_q", sq)
      val (key, keyByToken) = feature(s"${name}_k", sk)
      val sel = b.add(Op.Select(b.fresh(s"${name}_s"), query, key,
        Logits.Attention(leftmost, sq.map(vars), sk.map(vars), score(s, sq, sk), queryByToken, keyByToken)))
      val value = b.add(Op.ElementWise(b.fresh(s"${name}_v"), vk.map(vars) :+ Program.Pos,
        Output.Numerical(vk.map(n => Part.Scalar(NExpr.Ind(BExpr.Bit(vars(n))))) :+ Part.Copy(Program.Pos))))
      val agg = b.add(Op.Aggregate(b.fresh(s"${name}_a"), List(sel), value))
      def decode(e: Expr): BExpr = e match
        case Expr.Const(x)            => BExpr.Const(x)
        case Expr.Ref(n, Position.I)  => BExpr.Bit(vars(n))
        case Expr.Ref(n, Position.J)  => BExpr.Ge(NExpr.Coord(agg, vk.indexOf(n)), half)
        case Expr.Not(x)              => BExpr.Not(decode(x))
        case Expr.And(xs)             => BExpr.And(xs.map(decode))
        case Expr.Or(xs)              => BExpr.Or(xs.map(decode))
      val none = BExpr.Ge(NExpr.CoordAt(agg, vk.length, NExpr.Index(Program.Pos)), half)
      boolean(name, and(List(BExpr.Not(none), decode(v))))

    for d <- program.defs do
      val name = Brasp.nameOf(d)
      d match
        case Def.Bos(_) => byToken(name) = Set(0)
        case Def.Symbol(_, s) => byToken(name) = alphabet.indexOf(s) match
          case -1 => Set.empty
          case k  => Set(k + 1)
        case Def.Bool(_, e) if Brasp.refs(e).forall(r => byToken.contains(r.name)) =>
          byToken(name) = (0 until tokens).filter(holdsAt(e, _)).toSet
        case _ =>
      vars(name) = d match
        case Def.Bos(_) => boolean(name, BExpr.Is(Program.Token, 0))
        case Def.Symbol(_, s) =>
          boolean(name, alphabet.indexOf(s) match
            case -1 => BExpr.Const(false)
            case k  => BExpr.Is(Program.Token, k + 1))
        case Def.Bool(_, e)            => boolean(name, unary(e))
        case Def.Rightmost(_, s, v)    => attention(name, false, s, v)
        case Def.Leftmost(_, s, v)     => attention(name, true, s, v)
    val p = Program.prune(Program(alphabet, positions, b.ops.toList, if symbols.isEmpty then vars(program.output) else "",
      "B-RASP", symbols = FromCrasp.readout(symbols.map((x, n) => x -> vars(n)))))
    p.kinds
    p
