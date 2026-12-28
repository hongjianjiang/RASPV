package raspv.tracr

import scala.collection.mutable
import raspv.util.Json

final class Unsupported(message: String) extends Exception(message)

/** Expressions over the operators of a RASP program: a reference is the value
  * of an operator at the current position; Key and Query are the two values a
  * select predicate compares. Values are Boolean, Int, String and tuples. */
enum Ex:
  case Ref(node: Int)
  case Const(value: Boolean | Int | String)
  case Op(name: String, args: List[Ex])
  /** A tuple of Booleans is one of these. */
  case In(tuple: Ex, values: List[Vector[Boolean]])
  case Item(tuple: Ex, index: Int)
  case Key, Query

object Ex:
  val True: Ex = Const(true)
  val False: Ex = Const(false)
  def bool(b: Boolean): Ex = if b then True else False
  def int(i: Int): Ex = Const(i)
  def not(e: Ex): Ex = e match
    case Const(b: Boolean)     => bool(!b)
    case Op("not", List(x))    => x
    case _                     => Op("not", List(e))
  def and(x: Ex, y: Ex): Ex = (x, y) match
    case (True, _)              => y
    case (_, True)              => x
    case (False, _) | (_, False) => False
    case _                      => if x == y then x else Op("and", List(x, y))
  def or(x: Ex, y: Ex): Ex = (x, y) match
    case (False, _)            => y
    case (_, False)            => x
    case (True, _) | (_, True) => True
    case _                     => if x == y then x else Op("or", List(x, y))
  def cond(c: Ex, x: Ex, y: Ex): Ex = c match
    case Const(b: Boolean) => if b then x else y
    case _                 => Op("if", List(c, x, y))
  def op(name: String, args: Ex*): Ex = Op(name, args.toList)
  def tuple(args: Seq[Ex]): Ex = Op("tuple", args.toList)

  def children(e: Ex): List[Ex] = e match
    case Op(_, xs)  => xs
    case In(x, _)   => List(x)
    case Item(x, _) => List(x)
    case _          => Nil

  def map(e: Ex)(f: Ex => Ex): Ex = e match
    case Op(n, xs)  => Op(n, xs.map(f))
    case In(x, vs)  => In(f(x), vs)
    case Item(x, i) => Item(f(x), i)
    case _          => e

  /** The operators an expression reads, in order of first occurrence. */
  def refs(e: Ex): List[Int] =
    val out = mutable.LinkedHashSet.empty[Int]
    def go(x: Ex): Unit = x match
      case Ref(n) => out += n
      case _      => children(x).foreach(go)
    go(e)
    out.toList

  def size(e: Ex): Int = 1 + children(e).map(size).sum

/** One RASP operator. Width counts the positions j whose key makes the
  * predicate true with the query of position i: SelectorWidth(Select(...)). */
enum Node:
  case Tokens
  case Indices
  case Elementwise(ex: Ex) // reads at most two operators
  case Width(keys: Int, queries: Int, predicate: Ex)

/** A RASP program for Tracr (Lindner et al., NeurIPS 2023). A nonempty word is
  * accepted iff the output operator is true at its last position; `empty` is
  * the verdict on the empty word, which has no position in RASP. */
final case class Program(alphabet: List[String], nodes: Vector[Node], output: Int, empty: Boolean, source: String):

  def widths: Int = nodes.count { case _: Node.Width => true; case _ => false }

  /** The RASP semantics, to test translations without Tracr. */
  def accepts(word: IndexedSeq[String]): Boolean =
    if word.isEmpty then empty
    else
      val n = word.length
      val values = mutable.ArrayBuffer.empty[Vector[Any]]
      for node <- nodes do
        values += (node match
          case Node.Tokens  => word.toVector
          case Node.Indices => Vector.range(0, n)
          case Node.Elementwise(e) => Vector.tabulate(n)(i => Program.eval(e, values(_)(i), null, null))
          case Node.Width(k, q, p) =>
            Vector.tabulate(n)(i => (0 until n).count(j =>
              Program.eval(p, _ => throw IllegalStateException(), values(k)(j), values(q)(i)) == true)))
      values(output)(n - 1) == true

  /** Python source that builds the program with tracr.rasp. */
  def python: String =
    def name(i: Int): String = nodes(i) match
      case Node.Tokens  => "rasp.tokens"
      case Node.Indices => "rasp.indices"
      case _            => s"x$i"
    val b = StringBuilder(s"# RASP for Tracr, translated by RASPV from $source.\n" +
      "# A nonempty word is accepted iff `program` is True at its last position.\nfrom tracr.rasp import rasp\n\n")
    for (node, i) <- nodes.zipWithIndex do
      node match
        case Node.Tokens | Node.Indices => ()
        case Node.Elementwise(e) =>
          val args = Ex.refs(e) match
            case Nil => List(0)
            case xs  => xs
          val vars = args.zip(List("x", "y"))
          val body = Program.python(e, vars.toMap)
          val kind = if args.length == 1 then "Map" else "SequenceMap"
          b ++= s"x$i = rasp.$kind(lambda ${vars.map(_._2).mkString(", ")}: $body, ${args.map(name).mkString(", ")})\n"
        case Node.Width(k, q, p) =>
          b ++= s"x$i = rasp.SelectorWidth(rasp.Select(${name(k)}, ${name(q)}, lambda k, q: " +
            s"${Program.python(p, Map.empty)}))\n"
    b ++= s"\nprogram = ${name(output)}\nalphabet = ${alphabet.map(Program.quote).mkString("[", ", ", "]")}\n"
    b ++= s"accepts_empty_word = ${if empty then "True" else "False"}\n"
    b.toString

object Program:
  private def quote(s: String): String =
    val b = StringBuilder()
    Json.quote(s, b)
    b.toString

  private def eval(e: Ex, at: Int => Any, key: Any, query: Any): Any =
    def go(e: Ex): Any = e match
      case Ex.Ref(n)      => at(n)
      case Ex.Const(v)    => v
      case Ex.Key         => key
      case Ex.Query       => query
      case Ex.In(x, vs)   => vs.contains(go(x))
      case Ex.Item(x, i)  => go(x).asInstanceOf[Vector[Any]](i)
      case Ex.Op("and", List(x, y)) => bool(x) && bool(y)
      case Ex.Op("or", List(x, y))  => bool(x) || bool(y)
      case Ex.Op("if", List(c, x, y)) => if bool(c) then go(x) else go(y)
      case Ex.Op("tuple", xs)       => xs.map(go).toVector
      case Ex.Op("not", List(x))    => !bool(x)
      case Ex.Op("==", List(x, y))  => go(x) == go(y)
      case Ex.Op(name, List(x, y)) =>
        val (a, b) = (int(x), int(y))
        name match
          case "<"   => a < b
          case "<="  => a <= b
          case "+"   => a + b
          case "-"   => a - b
          case "%"   => Math.floorMod(a, b)
          case "min" => math.min(a, b)
          case "max" => math.max(a, b)
      case _ => throw IllegalStateException(s"cannot evaluate $e")
    def bool(e: Ex): Boolean = go(e).asInstanceOf[Boolean]
    def int(e: Ex): Int = go(e).asInstanceOf[Int]
    go(e)

  private def python(e: Ex, vars: Map[Int, String]): String =
    def lit(v: Any): String = v match
      case b: Boolean => if b then "True" else "False"
      case s: String  => quote(s)
      case v: Vector[?] => tuple(v.map(lit))
      case other      => other.toString
    def tuple(xs: Seq[String]): String = if xs.length == 1 then s"(${xs.head},)" else xs.mkString("(", ", ", ")")
    // Parentheses around every operand that is itself an operation.
    def arg(e: Ex): String = e match
      case Ex.Op("tuple" | "min" | "max", _) => go(e)
      case Ex.Op(_, _) | Ex.In(_, _)         => s"(${go(e)})"
      case _                                 => go(e)
    def go(e: Ex): String = e match
      case Ex.Ref(n)     => vars(n)
      case Ex.Const(v)   => lit(v)
      case Ex.Key        => "k"
      case Ex.Query      => "q"
      case Ex.In(x, vs)  => s"${arg(x)} in ${tuple(vs.map(lit))}"
      case Ex.Item(x, i) => s"${arg(x)}[$i]"
      case Ex.Op("tuple", xs)         => tuple(xs.map(go))
      case Ex.Op("not", List(x))      => s"not ${arg(x)}"
      case Ex.Op("if", List(c, x, y)) => s"${arg(x)} if ${arg(c)} else ${arg(y)}"
      case Ex.Op(n @ ("min" | "max"), List(x, y)) => s"$n(${go(x)}, ${go(y)})"
      case Ex.Op(n, List(x, y))       => s"${arg(x)} $n ${arg(y)}"
      case _ => throw IllegalStateException(s"cannot print $e")
    go(e)

/** Adds operators, sharing equal ones. Every elementwise operator reads at
  * most two others, which is what Tracr's Map and SequenceMap can do. */
final class Builder:
  private val nodes = mutable.ArrayBuffer[Node](Node.Tokens, Node.Indices)
  private val shared = mutable.HashMap.empty[Node, Int]
  val tokens: Ex = Ex.Ref(0)
  val indices: Ex = Ex.Ref(1)

  private def add(node: Node): Int = shared.getOrElseUpdate(node, { nodes += node; nodes.length - 1 })

  def node(e: Ex): Int = e match
    case Ex.Ref(n) => n
    case _         => add(Node.Elementwise(narrow(e)))

  /** An equal expression that reads at most two operators. Subexpressions that
    * read two or more become operators; then pairs of operators are packed. */
  private def narrow(e: Ex): Ex =
    if Ex.refs(e).length <= 2 then e
    else
      var out = Ex.map(e)(x => if Ex.refs(x).length >= 2 then Ex.Ref(node(x)) else x)
      while Ex.refs(out).length > 2 do
        val List(a, b) = Ex.refs(out).take(2): @unchecked
        val pair = Ex.Ref(node(Ex.tuple(List(Ex.Ref(a), Ex.Ref(b)))))
        def put(x: Ex): Ex = x match
          case Ex.Ref(`a`) => Ex.Item(pair, 0)
          case Ex.Ref(`b`) => Ex.Item(pair, 1)
          case _           => Ex.map(x)(put)
        out = put(out)
      out

  /** The value of a rule, as other rules read it: an operator of its own unless it is a small function of one. */
  def rule(e: Ex): Ex = if Ex.refs(e).length <= 1 && Ex.size(e) <= 20 then e else Ex.Ref(node(e))

  def width(keys: Ex, queries: Ex, predicate: Ex): Ex =
    val (k, q) = (node(keys), node(queries))
    Ex.Ref(add(Node.Width(k, q, predicate)))

  /** The number of positions j with cond(j) and i - hi <= j <= i - lo (no hi: from the first position on). */
  def count(cond: Ex, lo: Int, hi: Option[Int]): Ex =
    if cond == Ex.False then Ex.int(0)
    else if cond == Ex.True && lo == 0 && hi.isEmpty then Ex.op("+", indices, Ex.int(1))
    else
      val keys = Ex.cond(cond, indices, Ex.int(-1))
      val upper = if lo == 0 then Ex.Query else Ex.op("-", Ex.Query, Ex.int(lo))
      val below = Ex.and(Ex.op("<=", Ex.int(0), Ex.Key), Ex.op("<=", Ex.Key, upper))
      width(keys, indices,
        hi.fold(below)(h => Ex.and(below, Ex.op("<=", Ex.op("-", Ex.Query, Ex.int(h)), Ex.Key))))

  /** Only the operators that the output reads. */
  def program(alphabet: List[String], output: Ex, empty: Boolean, source: String): Program =
    val out = node(output)
    val used = mutable.TreeSet(0, 1)
    def visit(n: Int): Unit =
      if n < 2 || used.add(n) then
        nodes(n) match
          case Node.Elementwise(e) => Ex.refs(e).foreach(visit)
          case Node.Width(k, q, _) => visit(k); visit(q)
          case _                   => ()
    visit(out)
    val order = used.toVector
    val index = order.zipWithIndex.toMap
    def rename(e: Ex): Ex = e match
      case Ex.Ref(n) => Ex.Ref(index(n))
      case _         => Ex.map(e)(rename)
    val kept = order.map(nodes(_)).map {
      case Node.Elementwise(e) => Node.Elementwise(rename(e))
      case Node.Width(k, q, p) => Node.Width(index(k), index(q), p)
      case other               => other
    }
    Program(alphabet, kept, index(out), empty, source)
