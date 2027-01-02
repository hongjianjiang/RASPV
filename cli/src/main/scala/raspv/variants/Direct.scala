package raspv.variants

import java.util.IdentityHashMap
import scala.collection.mutable
import raspv.crasp.{Comparison, CRASP, LustreProperty, Properties, ToLustre}
import raspv.lustre.*
import raspv.lustre.{BinaryOperator as Op}

/** The Boolean rule `rule` says: this letter matches (rule `here`) and is chosen by select_closest before the last
  * earlier match. That is so if there is no earlier match, or if the distance to it is larger than the number of
  * matches so far, this one included. The count rule `matches` counts the letters that match; bos: BOS matches too. */
final case class Race(rule: String, here: String, matches: String, bos: Boolean)

/** A C-RASP program in which the rules of the races have no meaning yet. A race compares two counts that no C-RASP rule
  * has at the same position: C-RASP counts from the start of the word or a fixed number of steps back, and not from the last
  * match. Lustre gets a counter for it. */
final case class Direct(crasp: CRASP, races: List[Race]):
  /** The same Lustre as for C-RASP, with the races defined in the node `main`. */
  def define(p: Program, main: String): Program =
    Program(p.nodes.map { n =>
      if n.name != main || races.isEmpty then n
      else
        def since(r: Race) = s"__SINCE_${r.rule}__"
        val meaning = races.map { r =>
          val (distance, matches) = (Variable(since(r)), Variable(r.matches))
          r.rule -> BinaryOp(Op.And, Variable(r.here),
            if r.bos then BinaryOp(Op.Lt, BinaryOp(Op.Add, matches, IntLiteral(1)), distance)
            else BinaryOp(Op.Or, BinaryOp(Op.Eq, matches, IntLiteral(1)), BinaryOp(Op.Lt, matches, distance)))
        }.toMap
        if !meaning.keySet.subsetOf(n.equations.map(_.lhs).toSet) then throw IllegalStateException("a race without a rule")
        // The steps back to the last earlier match, or to BOS if there is none.
        val counters = races.map(r => Equation(since(r), BinaryOp(Op.Arrow, IntLiteral(1),
          IfThenElse(Pre(Variable(r.here)), IntLiteral(1), BinaryOp(Op.Add, Pre(Variable(since(r))), IntLiteral(1))))))
        n.copy(variables = n.variables ++ races.map(r => Parameter(since(r), LustreType.Int)),
          equations = n.equations.map(e => meaning.get(e.lhs).fold(e)(Equation(e.lhs, _))) ++ counters)
    })

  /** Runs the Lustre program itself on a word. */
  def accepts(word: Seq[String], output: String): Boolean =
    val m = ToLustre.alphabetMap(crasp.alphabet)
    word.nonEmpty && LustreRun(define(ToLustre.translate(crasp, Properties.MainFun, Properties.InVar, output), Properties.MainFun),
      Properties.MainFun, word.map(x => m(x).toLong).toVector).value(output, word.length - 1) == true

object Direct:
  def compare(a: Direct, outputA: String, b: Direct, outputB: String, relation: Comparison): LustreProperty =
    val p = Properties.compare(a.crasp, outputA, b.crasp, outputB, relation)
    p.copy(lustre = b.define(a.define(p.lustre, "left_" + Properties.MainFun), "right_" + Properties.MainFun))

/** The streams of a node with one input, by the meaning of Lustre; for tests and rasp check, without a solver. */
final class LustreRun(p: Program, main: String, input: Vector[Long]):
  private val nodes = p.nodes.map(n => n.name -> n).toMap

  private final class Instance(node: Node, inputs: List[Int => Any]):
    private val given_ = node.inputs.map(_.name).zip(inputs).toMap
    private val equations = node.equations.map(e => e.lhs -> e.rhs).toMap
    private val known = mutable.HashMap.empty[(String, Int), Any]
    private val calls = IdentityHashMap[Application, Instance]()
    private var open = Set.empty[(String, Int)]

    def value(name: String, t: Int): Any = given_.get(name) match
      case Some(f) => f(t)
      case None    => known.getOrElse((name, t), {
        if open((name, t)) then throw IllegalStateException(s"$name depends on itself at the same instant")
        open += ((name, t))
        val v = eval(equations.getOrElse(name, throw IllegalStateException(s"no equation for $name")), t)
        open -= ((name, t))
        known((name, t)) = v
        v
      })

    private def bool(e: Expr, t: Int) = eval(e, t).asInstanceOf[Boolean]
    private def int(e: Expr, t: Int) = eval(e, t).asInstanceOf[Long]
    private def eval(e: Expr, t: Int): Any = e match
      case Variable(n)         => value(n, t)
      case IntLiteral(v)       => v.trim.toLong
      case BoolLiteral(v)      => v
      case Pre(x)              => if t == 0 then throw IllegalStateException("pre at the first instant") else eval(x, t - 1)
      case Not(x)              => !bool(x, t)
      case IfThenElse(c, y, n) => if bool(c, t) then eval(y, t) else eval(n, t)
      case a: Application      =>
        val n = nodes(a.name)
        calls.computeIfAbsent(a, _ => Instance(n, a.arguments.map(x => (s: Int) => eval(x, s)))).value(n.outputs.head.name, t)
      case BinaryOp(op, l, r)  => op match
        case Op.Arrow => if t == 0 then eval(l, t) else eval(r, t)
        case Op.And   => bool(l, t) && bool(r, t)
        case Op.Or    => bool(l, t) || bool(r, t)
        case Op.Xor   => bool(l, t) != bool(r, t)
        case Op.Add   => int(l, t) + int(r, t)
        case Op.Sub   => int(l, t) - int(r, t)
        case Op.Mul   => int(l, t) * int(r, t)
        case Op.Div   => Math.floorDiv(int(l, t), int(r, t))
        case Op.Mod   => Math.floorMod(int(l, t), int(r, t))
        case Op.Eq    => eval(l, t) == eval(r, t)
        case Op.Neq   => eval(l, t) != eval(r, t)
        case Op.Lt    => int(l, t) < int(r, t)
        case Op.Le    => int(l, t) <= int(r, t)
        case Op.Gt    => int(l, t) > int(r, t)
        case Op.Ge    => int(l, t) >= int(r, t)

  private val top = Instance(nodes(main), List(input(_)))
  /** The value of a stream of the main node; earlier instants first, so that the recursion stays shallow. */
  def value(name: String, t: Int): Any = (0 to t).map(top.value(name, _)).last
