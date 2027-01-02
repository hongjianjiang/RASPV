package raspv.brasp

import scala.collection.mutable
import raspv.lustre.{BinaryOp, BinaryOperator as Op, BoolLiteral, Equation, Expr, IntLiteral, LustreType, Node, Not,
  Parameter, Pre, Variable}

/** The direct circuit of a B-RASP program (brasp.CircuitStudy, route direct-realizable: B-RASP -> strict-past LTL ->
  * AIGER) as a Lustre node, so that drasp verify can take a B-RASP program as its reference without the translation
  * to D-RASP. Instant t of both reads letter t + 1; the circuit accepts after it iff the program does. */
object CircuitLustre:
  private val Entry = "symbol = (\\d+) represents input symbol '(.*)' \\(bit-blasted.*".r

  /** The symbol that each input code stands for, from the comments of the circuit. */
  def symbols(aig: Array[Byte]): Map[Int, String] =
    val marker = "c\nsymbol = 0 represents input symbol '".getBytes("UTF-8")
    val at = aig.indexOfSlice(marker)
    if at < 0 then throw IllegalArgumentException("the circuit has no table of symbols")
    String(aig, at + 2, aig.length - at - 2, "US-ASCII").linesIterator.collect { case Entry(k, s) => k.toInt -> s }.toMap

  /** name(inVar: int) returns (outVar: bool), where inVar carries the letter codes `codes`. The circuit numbers the
    * letters in the order of the program's alphabet; its comments, in ASCII, must name the same letters. */
  def node(aig: Array[Byte], name: String, inVar: String, outVar: String, alphabet: List[String],
      codes: Map[String, Int]): Node =
    val (inputs, latches, outputs, gates) = Drivers.readAiger(aig)
    if outputs.length != 1 then throw IllegalArgumentException(s"expected one output, got ${outputs.length}")
    val table = symbols(aig)
    for (a, k) <- alphabet.zipWithIndex if !table.get(k).contains(String(a.getBytes("US-ASCII"), "US-ASCII")) do
      throw IllegalArgumentException(s"the circuit has another symbol than '$a' at $k: ${table.get(k)}")
    val firstLatch = inputs + 1
    val firstGate = firstLatch + latches.length
    val gate = gates.map((lhs, a, b) => (lhs >> 1) -> (a, b)).toMap
    val uses = mutable.HashMap.empty[Int, Int].withDefaultValue(0)
    for l <- latches ++ outputs ++ gates.flatMap((_, a, b) => List(a, b)) do uses(l >> 1) += 1
    def streamOf(v: Int): String =
      if v < firstLatch then s"c_i$v" else if v < firstGate then s"c_l$v" else s"c_a$v"
    def literal(l: Int): Expr =
      val v = l >> 1
      if v == 0 then BoolLiteral(l == 1)
      else
        // A gate that is read once is written where it is read.
        val x = gate.get(v) match
          case Some((a, b)) if uses(v) == 1 => BinaryOp(Op.And, literal(a), literal(b))
          case _                            => Variable(streamOf(v))
        if (l & 1) == 1 then Not(x) else x
    val equations = mutable.ArrayBuffer.empty[Equation]
    for v <- 1 to inputs do
      val set = alphabet.zipWithIndex.collect { case (a, k) if (k >> (v - 1) & 1) == 1 => codes(a) }.sorted
      equations += Equation(streamOf(v), set.map(c => BinaryOp(Op.Eq, Variable(inVar), IntLiteral(c)))
        .reduceOption[Expr](BinaryOp(Op.Or, _, _)).getOrElse(BoolLiteral(false)))
    for (next, k) <- latches.zipWithIndex do
      equations += Equation(streamOf(firstLatch + k), literal(next) match
        case c: BoolLiteral => BinaryOp(Op.Arrow, BoolLiteral(false), c)
        case x              => BinaryOp(Op.Arrow, BoolLiteral(false), Pre(x)))
    for (lhs, a, b) <- gates if uses(lhs >> 1) != 1 do
      equations += Equation(streamOf(lhs >> 1), BinaryOp(Op.And, literal(a), literal(b)))
    val locals = equations.toList.map(e => Parameter(e.lhs, LustreType.Bool))
    Node(name, List(Parameter(inVar, LustreType.Int)), List(Parameter(outVar, LustreType.Bool)), locals, Nil,
      equations.toList :+ Equation(outVar, literal(outputs(0))), Nil)
