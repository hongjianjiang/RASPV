package raspv.lustre

import scala.collection.mutable
import scala.util.control.ControlThrowable
import raspv.lustre.BinaryOperator as Op

/** A Lustre program outside the translation to a transition system. */
final class HornError(message: String) extends IllegalArgumentException(message)

/** The translation took longer than allowed. */
final class HornTimeout extends RuntimeException("the translation to a transition system ran out of time")

/** A Lustre program with one integer input that carries letter codes, as a transition system over few integer
  * and Boolean state variables, for Horn-clause solvers (smtlib) and Kind2 (lustre).
  *
  * The calls are inlined and every stream becomes a term over the state before the instant and the letter of
  * the instant. The state holds
  *  - len, the number of instants so far;
  *  - for a term x that is summed up over the instants, the sum of x so far (Acc);
  *  - for k >= 1 and a letter a, whether the k-th last letter was a (Prev);
  *  - streams that depend on their own past in any other way, as they were at the last instant (Last).
  * It starts with zeros and false. An integer term is a linear combination of atoms in normal form, so sums that
  * both programs of a comparison keep, or that follow from others, are stored once: a sum of x = 2 [a] + 3 is
  * 2 n_a + 3 len, and pre of a term is the term over the state one instant earlier (a sum so far minus its last
  * summand), not a new state variable. The first letter has no counter, n_0 = len - n_1 - ... . A product with an
  * indicator is a case split, so arithmetic is linear unless two sums are multiplied. `x -> y` is y corrected at
  * the first instant (len = 0), where y is read over the initial state; in most cases there is nothing to correct.
  *
  * The property (the checks of the main node) must hold at every instant, for every sequence of letters.
  * Stops with HornTimeout after the given seconds. */
final class Horn(program: Program, main: String, codes: Vector[Int], seconds: Double = Double.PositiveInfinity):
  import Horn.*

  private val deadline = System.nanoTime() / 1e9 + seconds
  private val letters = codes.length
  if letters == 0 then throw HornError("empty alphabet")
  private val nodes = program.nodes.map(n => n.name -> n).toMap

  // -- terms ---------------------------------------------------------------------------------------------

  private val atoms = mutable.ArrayBuffer.empty[Atom]
  private val atomId = mutable.HashMap.empty[Atom, Int]
  private val bools = mutable.ArrayBuffer.empty[BTerm]
  private val boolId = mutable.HashMap.empty[BTerm, Int]
  private val slots = mutable.ArrayBuffer.empty[Slot]
  private val slotId = mutable.HashMap.empty[Slot, Int]
  /** The values of the streams of Last slots, and those still to compute. */
  private val lastValue = mutable.HashMap.empty[Int, Term]
  private val pending = mutable.Queue.empty[(Int, () => Term)]

  private def atom(a: Atom): Int = atomId.getOrElseUpdate(a, { atoms += a; atoms.length - 1 })
  private def bool(b: BTerm): Int = boolId.getOrElseUpdate(b, { bools += b; bools.length - 1 })
  private def slot(s: Slot): Int = slotId.getOrElseUpdate(s, { slots += s; slots.length - 1 })

  private val False = bool(BTerm.Const(false))
  private val True = bool(BTerm.Const(true))
  private def const(b: Boolean): Int = if b then True else False

  private def lin(a: Int): Lin = Lin(0, Map(a -> BigInt(1)))
  private def intSlot(s: Slot): Lin = lin(atom(Atom.State(slot(s))))
  private def boolSlot(s: Slot): Int = bool(BTerm.State(slot(s)))
  private val Len: Lin = intSlot(Slot.Len)

  private def add(x: Lin, y: Lin, k: BigInt = 1): Lin =
    if k == 0 then x
    else
      val m = mutable.HashMap.from(x.cs)
      for (a, c) <- y.cs do
        val v = m.getOrElse(a, BigInt(0)) + k * c
        if v == 0 then m -= a else m(a) = v
      Lin(x.k + k * y.k, m.toMap)

  private def scale(k: BigInt, x: Lin): Lin = add(Lin(0), x, k)
  private def sum(k: BigInt, xs: Iterable[(Lin, BigInt)]): Lin =
    if System.nanoTime() / 1e9 > deadline then throw HornTimeout()
    var constant = k
    val m = mutable.HashMap.empty[Int, BigInt]
    for (x, by) <- xs if by != 0 do
      constant += by * x.k
      for (a, c) <- x.cs do
        val v = m.getOrElse(a, BigInt(0)) + by * c
        if v == 0 then m -= a else m(a) = v
    Lin(constant, m.toMap)

  /** 1 where b holds, else 0. A set of letters is the sum of its letters, and the first letter is 1 minus the others. */
  private def ind(b: Int): Lin = bools(b) match
    case BTerm.Const(v) => Lin(if v then 1 else 0)
    case BTerm.Letters(s) =>
      val (k, sign, rest) = if s(0) then (1, -1, (0 until letters).toSet -- s) else (0, 1, s)
      Lin(k, rest.map(a => atom(Atom.Gate(bool(BTerm.Letters(Set(a))), One)) -> BigInt(sign)).toMap)
    case BTerm.Not(x) => add(Lin(1), ind(x), -1)
    case _            => lin(atom(Atom.Gate(b, One)))

  /** x where b holds, else 0. */
  private def gate(b: Int, x: Lin): Lin =
    if b == False then Lin(0)
    else if b == True then x
    else if x.cs.size > MaxGated then lin(atom(Atom.Pick(b, x)))
    else
      sum(0, List((ind(b), x.k)) ++ x.cs.toList.sortBy(_._1).map { (a, c) =>
        atoms(a) match
          case Atom.Gate(b2, One) => (ind(and(List(b, b2))), c)
          case Atom.Gate(b2, a2)  =>
            val both = and(List(b, b2))
            (if both == False then Lin(0) else lin(atom(Atom.Gate(both, a2))), c)
          case Atom.Pick(b2, y) => (gate(and(List(b, b2)), y), c)
          case _ => bools(b) match
            case BTerm.Not(nb) => (add(lin(a), lin(atom(Atom.Gate(nb, a))), -1), c)
            case _             => (lin(atom(Atom.Gate(b, a))), c)
      })

  private def ite(b: Int, x: Lin, y: Lin): Lin = add(y, gate(b, add(x, y, -1)))

  private def mul(x: Lin, y: Lin): Lin =
    if x.cs.isEmpty then scale(x.k, y)
    else if y.cs.isEmpty then scale(y.k, x)
    else
      sum(x.k * y.k, List((x.copy(k = 0), y.k), (y.copy(k = 0), x.k)) ++
        (for (a, c) <- x.cs.toList; (b, d) <- y.cs.toList yield (mulAtoms(a, b), c * d)))

  private def mulAtoms(a: Int, b: Int): Lin = (atoms(a), atoms(b)) match
    case (Atom.Gate(c, One), _) => gate(c, lin(b))
    case (_, Atom.Gate(c, One)) => gate(c, lin(a))
    case (Atom.Gate(c, x), _)   => gate(c, mulAtoms(x, b))
    case (_, Atom.Gate(c, x))   => gate(c, mulAtoms(a, x))
    case (Atom.Pick(c, x), _)   => gate(c, mul(x, lin(b)))
    case (_, Atom.Pick(c, x))   => gate(c, mul(x, lin(a)))
    case _                      => lin(atom(Atom.Mul(math.min(a, b), math.max(a, b))))

  private def divMod(x: Lin, m: BigInt, div: Boolean): Lin =
    if m <= 0 then throw HornError(s"a division by $m")
    // The quotient and remainder of the reduced term; x = m * whole + reduced.
    val reduced = Lin(x.k.mod(m), x.cs.map((a, c) => a -> c.mod(m)).filter(_._2 != 0))
    val whole = add(x, reduced, -1)
    val rest = if reduced.cs.isEmpty then Lin(if div then 0 else reduced.k)
      else lin(atom(if div then Atom.Div(reduced, m) else Atom.Mod(reduced, m)))
    if div then add(Lin(whole.k / m, whole.cs.map((a, c) => a -> c / m)), rest) else rest

  // Comparisons and Boolean terms, in negation normal form.

  /** The letters where p holds of the value of x, if x depends on the letter only. */
  private def byLetter(x: Lin, p: BigInt => Boolean): Option[Int] =
    val single = x.cs.toList.map { (a, c) => atoms(a) match
      case Atom.Gate(b, One) => bools(b) match
        case BTerm.Letters(s) => Some((s, c))
        case _                => None
      case _ => None
    }
    Option.when(single.forall(_.isDefined))(letterSet((0 until letters)
      .filter(l => p(x.k + single.flatten.filter(_._1(l)).map(_._2).sum)).toSet))

  private def letterSet(s: Set[Int]): Int =
    if s.isEmpty then False else if s.size == letters then True else bool(BTerm.Letters(s))

  /** b, if x is k + c [b]. */
  private def oneIndicator(x: Lin, p: BigInt => Boolean): Option[Int] =
    if x.cs.size != 1 then None
    else atoms(x.cs.head._1) match
      case Atom.Gate(b, One) => Some((p(x.k), p(x.k + x.cs.head._2)) match
        case (false, true) => b
        case (true, false) => not(b)
        case (v, _)        => const(v))
      case _ => None

  /** Atoms that are never negative, at any instant. */
  private def nonnegative(a: Int): Boolean = atoms(a) match
    case Atom.State(s)   => slots(s) match
      case Slot.Len    => true
      case Slot.Acc(x) => nonnegative(x)
      case _           => false
    case Atom.Gate(_, x) => x == One || nonnegative(x)
    case Atom.Pick(_, x) => x.k >= 0 && x.cs.forall((y, c) => c > 0 && nonnegative(y))
    case Atom.Mod(_, _)  => true
    case Atom.Div(x, _)  => x.k >= 0 && x.cs.forall((y, c) => c > 0 && nonnegative(y))
    case Atom.Mul(x, y)  => nonnegative(x) && nonnegative(y)

  private def ge0(x: Lin): Int = byLetter(x, _ >= 0).orElse(oneIndicator(x, _ >= 0)).orElse(
    if x.k >= 0 && x.cs.forall((a, c) => c > 0 && nonnegative(a)) then Some(True)
    else if x.k < 0 && x.cs.forall((a, c) => c < 0 && nonnegative(a)) then Some(False)
    else None).getOrElse {
    val g = x.cs.values.foldLeft(BigInt(0))(_.gcd(_))
    bool(BTerm.Ge(Lin(floorDiv(x.k, g), x.cs.map((a, c) => a -> c / g))))
  }

  private def eq0(x: Lin): Int = byLetter(x, _ == 0).orElse(oneIndicator(x, _ == 0)).getOrElse {
    val g = x.cs.values.foldLeft(BigInt(0))(_.gcd(_))
    if x.k.mod(g) != 0 then False
    else
      val s = if x.cs.minBy(_._1)._2 < 0 then -g else g
      bool(BTerm.Eq(Lin(x.k / s, x.cs.map((a, c) => a -> c / s))))
  }

  private def not(b: Int): Int = bools(b) match
    case BTerm.Const(v)   => const(!v)
    case BTerm.Letters(s) => letterSet((0 until letters).toSet -- s)
    case BTerm.Ge(x)      => ge0(add(Lin(-1), x, -1))
    case BTerm.Not(x)     => x
    case BTerm.And(xs)    => or(xs.toList.map(not))
    case BTerm.Or(xs)     => and(xs.toList.map(not))
    case BTerm.Iff(x, y)  => iff(x, not(y))
    case _                => bool(BTerm.Not(b))

  private def and(xs: List[Int]): Int = junction(xs, true)
  private def or(xs: List[Int]): Int = junction(xs, false)

  private def junction(xs: List[Int], conj: Boolean): Int =
    val (unit, zero) = if conj then (True, False) else (False, True)
    val flat = xs.flatMap(x => bools(x) match
      case BTerm.And(ys) if conj => ys.toList
      case BTerm.Or(ys) if !conj => ys.toList
      case _                     => List(x)).filter(_ != unit).toSet
    val sets = flat.toList.collect { x => bools(x) match { case BTerm.Letters(s) => s } }
    val rest = flat.filter(x => bools(x) match { case BTerm.Letters(_) => false; case _ => true })
    val all =
      if sets.isEmpty then rest
      else rest + letterSet(if conj then sets.reduce(_ & _) else sets.reduce(_ | _))
    if all.contains(zero) || rest.exists(x => bools(x) match { case BTerm.Not(y) => rest(y); case _ => false }) then zero
    else (all - unit).toList match
      case Nil     => unit
      case List(x) => x
      case _       => bool(if conj then BTerm.And(all - unit) else BTerm.Or(all - unit))

  private def iff(x: Int, y: Int): Int =
    if x == y then True
    else if x == True then y
    else if y == True then x
    else if x == False then not(y)
    else if y == False then not(x)
    else (bools(x), bools(y)) match
      case (BTerm.Letters(s), BTerm.Letters(t)) =>
        letterSet((0 until letters).filter(l => s(l) == t(l)).toSet)
      case (BTerm.Not(u), BTerm.Not(v)) => iff(u, v)
      case _ => if not(x) == y then False else bool(BTerm.Iff(math.min(x, y), math.max(x, y)))

  // -- the past ------------------------------------------------------------------------------------------

  private val prevInt = mutable.HashMap.empty[Int, Lin]
  private val prevBool = mutable.HashMap.empty[Int, Int]

  /** The term one instant earlier, over the current state. At the first instant its value means nothing. */
  private def back(x: Lin): Lin = sum(x.k, x.cs.toList.sortBy(_._1).map((a, c) => (backAtom(a), c)))

  private def backAtom(a: Int): Lin = prevInt.getOrElseUpdate(a, atoms(a) match
    case Atom.State(s) => slots(s) match
      case Slot.Len    => add(Len, Lin(-1))
      case Slot.Acc(x) => add(lin(a), backAtom(x), -1)
      case _           => intSlot(Slot.Older(s))
    case Atom.Gate(b, One) => ind(backBool(b))
    case Atom.Gate(b, x)   => gate(backBool(b), backAtom(x))
    case Atom.Pick(b, x)   => gate(backBool(b), back(x))
    case Atom.Mod(x, m)    => divMod(back(x), m, false)
    case Atom.Div(x, m)    => divMod(back(x), m, true)
    case Atom.Mul(x, y)    => mul(backAtom(x), backAtom(y)))

  private def backBool(b: Int): Int = prevBool.getOrElseUpdate(b, bools(b) match
    case BTerm.Const(_) => b
    case BTerm.State(s) => slots(s) match
      case Slot.Prev(k, l) => boolSlot(Slot.Prev(k + 1, l))
      case _               => boolSlot(Slot.Older(s))
    case BTerm.Letters(s) =>
      if s(0) then not(backBool(not(b))) else or(s.toList.sorted.map(l => boolSlot(Slot.Prev(1, l))))
    case BTerm.Ge(x)     => ge0(back(x))
    case BTerm.Eq(x)     => eq0(back(x))
    case BTerm.Not(x)    => not(backBool(x))
    case BTerm.And(xs)   => and(xs.toList.map(backBool))
    case BTerm.Or(xs)    => or(xs.toList.map(backBool))
    case BTerm.Iff(x, y) => iff(backBool(x), backBool(y)))

  // The value of a term over the initial state (a term in the letter).

  private def atStart(x: Lin): Lin = sum(x.k, x.cs.toList.map((a, c) => (startAtom(a), c)))
  private def startAtom(a: Int): Lin = atoms(a) match
    case Atom.State(_)     => Lin(0)
    case Atom.Gate(b, One) => ind(startBool(b))
    case Atom.Gate(b, x)   => gate(startBool(b), startAtom(x))
    case Atom.Pick(b, x)   => gate(startBool(b), atStart(x))
    case Atom.Mod(x, m)    => divMod(atStart(x), m, false)
    case Atom.Div(x, m)    => divMod(atStart(x), m, true)
    case Atom.Mul(x, y)    => mul(startAtom(x), startAtom(y))
  private def startBool(b: Int): Int = bools(b) match
    case BTerm.Const(_) | BTerm.Letters(_) => b
    case BTerm.State(_)  => False
    case BTerm.Ge(x)     => ge0(atStart(x))
    case BTerm.Eq(x)     => eq0(atStart(x))
    case BTerm.Not(x)    => not(startBool(x))
    case BTerm.And(xs)   => and(xs.toList.map(startBool))
    case BTerm.Or(xs)    => or(xs.toList.map(startBool))
    case BTerm.Iff(x, y) => iff(startBool(x), startBool(y))

  // -- sums ------------------------------------------------------------------------------------------------

  /** The sum of x over the instants up to and including the current one. */
  private def total(x: Lin): Lin =
    sum(0, List((add(Len, Lin(1)), x.k)) ++ x.cs.toList.sortBy(_._1).map((a, c) => (add(soFar(a), lin(a)), c)))

  /** The sum of an atom over the instants before the current one. A condition on the position modulo a constant
    * is counted by a division; conditions on the letter and such a position are compared by their tables. */
  private def soFar(a: Int): Lin = atoms(a) match
    case Atom.Gate(b, One) =>
      periodic(b) match
        case Some((l, table)) =>
          val rows = (0 until letters).map(s => (0 until l).filter(r => table((s, r))).toSet)
          if rows.forall(_ == rows.head) then
            // positions len = r (mod l) before the current one: (len - r - 1) / l + 1 of them, rounded down
            sum(0, rows.head.toList.map(r => (divMod(add(Len, Lin(l - r - 1)), l, true), BigInt(1))))
          else intSlot(Slot.Acc(tables.getOrElseUpdate((l, table), a)))
        case None => intSlot(Slot.Acc(a))
    case _ => intSlot(Slot.Acc(a))

  private val tables = mutable.HashMap.empty[(Int, Set[(Int, Int)]), Int]

  /** The pairs (letter, len mod L) where b holds, for the least L, if b depends on them only and L > 1. */
  private def periodic(b: Int): Option[(Int, Set[(Int, Int)])] =
    val moduli = mutable.Set.empty[Int]
    val lenAtom = Len.cs.head._1
    def okInt(x: Lin): Boolean = x.cs.keys.forall(okAtom)
    def okAtom(a: Int): Boolean = atoms(a) match
      case Atom.Gate(c, One)                              => ok(c)
      case Atom.Mod(x, m) if x.cs.keySet == Set(lenAtom) && m <= 64 => moduli += m.toInt; true
      case _                                              => false
    def ok(c: Int): Boolean = bools(c) match
      case BTerm.Const(_) | BTerm.Letters(_) => true
      case BTerm.State(_)                    => false
      case BTerm.Ge(x)                       => okInt(x)
      case BTerm.Eq(x)                       => okInt(x)
      case BTerm.Not(x)                      => ok(x)
      case BTerm.And(xs)                     => xs.forall(ok)
      case BTerm.Or(xs)                      => xs.forall(ok)
      case BTerm.Iff(x, y)                   => ok(x) && ok(y)
    if !ok(b) || moduli.isEmpty then None
    else
      val full = moduli.foldLeft(1)((x, y) => x / BigInt(x).gcd(y).toInt * y)
      if full > 256 then None
      else
        val lenSlot = slotId(Slot.Len)
        val at = (0 until letters).map(s => (0 until full).map(r => Eval(Map(lenSlot -> BigInt(r)), s).bool(b)))
        val l = (1 to full).find(d => full % d == 0 && at.forall(row => (0 until full).forall(r => row(r) == row(r % d)))).get
        Some((l, (for s <- 0 until letters; r <- 0 until l if at(s)(r) yield (s, r)).toSet))

  // -- streams -------------------------------------------------------------------------------------------

  /** A node instance: the values of its inputs are terms of the caller. */
  private final class Scope(val node: Node, args: List[() => Term]):
    val inputs: Map[String, () => Term] = node.inputs.map(_.name).zip(args).toMap
    val equations: Map[String, Expr] = node.equations.map(e => e.lhs -> e.rhs).toMap
    val values = mutable.HashMap.empty[String, Term]
    val open = mutable.Set.empty[String]
    val calls = mutable.HashMap.empty[Application, Scope]

  /** A stream was read at the instant at which it is being computed. */
  private final class Cycle extends ControlThrowable

  private def int(t: Term): Lin = t match
    case Left(x)  => x
    case Right(_) => throw HornError("a Boolean stream where an integer is expected")
  private def boolOf(t: Term): Int = t match
    case Right(x) => x
    case Left(_)  => throw HornError("an integer stream where a Boolean is expected")

  private def isInt(s: Scope, name: String): Boolean =
    (s.node.inputs ++ s.node.outputs ++ s.node.variables).find(_.name == name)
      .getOrElse(throw HornError(s"undeclared stream $name")).tpe == LustreType.Int

  private def stream(s: Scope, name: String): Term = s.values.get(name) match
    case Some(t) => t
    case None =>
      if s.inputs.contains(name) then s.inputs(name)()
      else
        val rhs = s.equations.getOrElse(name, throw HornError(s"no equation for $name"))
        if !s.open.add(name) then throw Cycle()
        try
          val v = rhs match
            case BinaryOp(Op.Arrow, first, later) => arrow(s, first, later, Some(name))
            case _                                => value(s, rhs)
          s.values(name) = v
          v
        finally s.open -= name

  private def value(s: Scope, e: Expr): Term = e match
    case Variable(n)         => stream(s, n)
    case IntLiteral(v)       => Left(Lin(BigInt(v)))
    case BoolLiteral(b)      => Right(const(b))
    case Not(x)              => Right(not(boolOf(value(s, x))))
    case Pre(x)              => pre(s, x)
    case IfThenElse(c, t, f) => choose(boolOf(value(s, c)), value(s, t), value(s, f))
    case call @ Application(name, args) =>
      val callee = nodes.getOrElse(name, throw HornError(s"unknown node $name"))
      if callee.outputs.length != 1 then throw HornError(s"$name does not have one output")
      val inner = s.calls.getOrElseUpdate(call, Scope(callee, args.map(a => () => value(s, a))))
      stream(inner, callee.outputs.head.name)
    case BinaryOp(op, l, r) =>
      if op == Op.Arrow then arrow(s, l, r, None)
      else
        val x = value(s, l)
        val y = value(s, r)
        def less(a: Term, b: Term, by: Int) = Right(ge0(add(add(int(b), int(a), -1), Lin(-by))))
        op match
          case Op.And => Right(and(List(boolOf(x), boolOf(y))))
          case Op.Or  => Right(or(List(boolOf(x), boolOf(y))))
          case Op.Xor => Right(not(iff(boolOf(x), boolOf(y))))
          case Op.Add => Left(add(int(x), int(y)))
          case Op.Sub => Left(add(int(x), int(y), -1))
          case Op.Mul => Left(mul(int(x), int(y)))
          case Op.Mod => constant(y) match
            case Some(m) => Left(divMod(int(x), m, false))
            case None    => throw HornError("mod by a stream")
          case Op.Eq  => equal(x, y)
          case Op.Neq => Right(not(boolOf(equal(x, y))))
          case Op.Lt  => less(x, y, 1)
          case Op.Le  => less(x, y, 0)
          case Op.Gt  => less(y, x, 1)
          case Op.Ge  => less(y, x, 0)
          case other  => throw HornError(s"the operator ${other.text}")

  private def constant(t: Term): Option[BigInt] = t.left.toOption.filter(_.cs.isEmpty).map(_.k)

  private def equal(x: Term, y: Term): Term = Right((x, y) match
    case (Right(a), Right(b)) => iff(a, b)
    case _                    => eq0(add(int(x), int(y), -1)))

  private def choose(c: Int, x: Term, y: Term): Term = (x, y) match
    case (Right(a), Right(b)) => Right(if a == b then a else or(List(and(List(c, a)), and(List(not(c), b)))))
    case _                    => Left(ite(c, int(x), int(y)))

  private var expressions = 0

  /** pre x: x one instant earlier; a stream whose computation needs this very value gets a state variable. */
  private def pre(s: Scope, x: Expr): Term =
    x match
      case Variable(n) if s.open(n) => last(s, x)
      case _ =>
        try value(s, x) match
          case Left(t)  => Left(back(t))
          case Right(b) => Right(backBool(b))
        catch case _: Cycle => last(s, x)

  /** A state variable for x as it was at the last instant. */
  private def last(s: Scope, x: Expr): Term =
    val int = isIntExpr(s, x)
    val id = lastId.getOrElseUpdate((s, x), {
      expressions += 1
      val fresh = slot(Slot.Last(expressions, int))
      pending += ((fresh, () => value(s, x)))
      fresh
    })
    if int then Left(lin(atom(Atom.State(id)))) else Right(bool(BTerm.State(id)))
  private val lastId = mutable.HashMap.empty[(Scope, Expr), Int]

  private def isIntExpr(s: Scope, e: Expr): Boolean = e match
    case Variable(n)         => isInt(s, n)
    case IntLiteral(_)       => true
    case IfThenElse(_, t, _) => isIntExpr(s, t)
    case Pre(x)              => isIntExpr(s, x)
    case Application(n, _)   => nodes.get(n).exists(_.outputs.head.tpe == LustreType.Int)
    case BinaryOp(op, l, _)  => op match
      case Op.Arrow                               => isIntExpr(s, l)
      case Op.Add | Op.Sub | Op.Mul | Op.Div | Op.Mod => true
      case _                                      => false
    case _ => false

  private val First: Int = eq0(Len)

  /** first -> later, where later may read the stream `name` itself under pre. */
  private def arrow(s: Scope, first: Expr, later: Expr, name: Option[String]): Term =
    val a = value(s, first)
    val b = value(s, later)
    val self = name.flatMap(n => lastId.get((s, Variable(n))))
    (a, b) match
      case (Left(x), Left(y)) =>
        val own = self.map(id => atom(Atom.State(id)))
        own.filter(o => y.cs.get(o).contains(BigInt(1))).map(o => (o, y.copy(cs = y.cs - o))) match
          case Some((o, step)) if !step.cs.keys.exists(mentions(_, self.get)) =>
            // x -> pre s + step: the sum of the steps, plus what the first instant has besides its step
            val offset = add(atStart(x), atStart(step), -1)
            if offset.cs.nonEmpty then Left(add(total(step), total(gate(First, offset)))) else Left(add(total(step), offset))
          case _ =>
            val offset = add(atStart(x), atStart(y), -1)
            Left(add(y, gate(First, offset)))
      case (Right(x), Right(y)) =>
        if startBool(y) == startBool(x) then b
        else Right(or(List(and(List(First, x)), and(List(not(First), y)))))
      case _ => throw HornError("streams of different types")

  /** Whether an atom reads this state variable, also through a sum. */
  private def mentions(a: Int, s: Int): Boolean =
    val seen = mutable.Set.empty[Int]
    val seenB = mutable.Set.empty[Int]
    def goAtom(x: Int): Boolean = seen.add(x) && (atoms(x) match
      case Atom.State(t) => t == s || (slots(t) match { case Slot.Acc(y) => goAtom(y); case Slot.Older(o) => o == s; case _ => false })
      case Atom.Gate(b, y) => goBool(b) || (y != One && goAtom(y))
      case Atom.Pick(b, y) => goBool(b) || y.cs.keys.exists(goAtom)
      case Atom.Mod(y, _)  => y.cs.keys.exists(goAtom)
      case Atom.Div(y, _)  => y.cs.keys.exists(goAtom)
      case Atom.Mul(y, z)  => goAtom(y) || goAtom(z))
    def goBool(b: Int): Boolean = seenB.add(b) && (bools(b) match
      case BTerm.Const(_) | BTerm.Letters(_) => false
      case BTerm.State(t)  => t == s || (slots(t) match { case Slot.Older(o) => o == s; case _ => false })
      case BTerm.Ge(x)     => x.cs.keys.exists(goAtom)
      case BTerm.Eq(x)     => x.cs.keys.exists(goAtom)
      case BTerm.Not(x)    => goBool(x)
      case BTerm.And(xs)   => xs.exists(goBool)
      case BTerm.Or(xs)    => xs.exists(goBool)
      case BTerm.Iff(x, y) => goBool(x) || goBool(y))
    goAtom(a)

  // -- the system -----------------------------------------------------------------------------------------

  private val property: Int =
    val top = nodes.getOrElse(main, throw HornError(s"unknown node $main"))
    if top.inputs.length != 1 then throw HornError(s"$main does not have one input")
    val code: Term = Left(sum(0, codes.indices.map(l => (ind(letterSet(Set(l))), BigInt(codes(l))))))
    val scope = Scope(top, List(() => code))
    val p = and(top.checks.map(c => boolOf(stream(scope, c.name))))
    while pending.nonEmpty do
      val (id, v) = pending.dequeue()
      lastValue(id) = v()
    p

  /** The value of a state variable after the instant. */
  private def next(s: Int): Term = slots(s) match
    case Slot.Len        => Left(add(Len, Lin(1)))
    case Slot.Acc(a)     => Left(add(lin(atom(Atom.State(s))), lin(a)))
    case Slot.Prev(1, l) => Right(letterSet(Set(l)))
    case Slot.Prev(k, l) => Right(boolSlot(Slot.Prev(k - 1, l)))
    case Slot.Older(t)   => if isIntSlot(t) then Left(lin(atom(Atom.State(t)))) else Right(bool(BTerm.State(t)))
    case Slot.Last(_, _) => lastValue(s)

  private def isIntSlot(s: Int): Boolean = slots(s) match
    case Slot.Len | Slot.Acc(_) => true
    case Slot.Prev(_, _)        => false
    case Slot.Older(t)          => isIntSlot(t)
    case Slot.Last(_, int)      => int

  /** Whether the translation already simplified the property to true: a solver then has nothing left to prove. */
  def trivial: Boolean = property == True

  // What the property reads, in definition order: atoms and Boolean terms after their parts.
  private val stateOrder = mutable.LinkedHashSet.empty[Int]
  private val steps = mutable.LinkedHashMap.empty[Int, Term]
  private val defined = mutable.LinkedHashSet.empty[Either[Int, Int]] // Left: atom, Right: Boolean term

  private def reach(t: Term): Unit = t match
    case Left(x)  => x.cs.keys.toList.sorted.foreach(reachAtom)
    case Right(b) => reachBool(b)
  private def reachAtom(a: Int): Unit = if !defined(Left(a)) then
    atoms(a) match
      case Atom.State(s)   => stateOrder += s
      case Atom.Gate(b, x) => reachBool(b); if x != One then reachAtom(x)
      case Atom.Pick(b, x) => reachBool(b); reach(Left(x))
      case Atom.Mod(x, _)  => reach(Left(x))
      case Atom.Div(x, _)  => reach(Left(x))
      case Atom.Mul(x, y)  => reachAtom(x); reachAtom(y)
    defined += Left(a)
  private def reachBool(b: Int): Unit = if !defined(Right(b)) then
    bools(b) match
      case BTerm.State(s)                    => stateOrder += s
      case BTerm.Const(_) | BTerm.Letters(_) =>
      case BTerm.Ge(x)                       => reach(Left(x))
      case BTerm.Eq(x)                       => reach(Left(x))
      case BTerm.Not(x)                      => reachBool(x)
      case BTerm.And(xs)                     => xs.toList.sorted.foreach(reachBool)
      case BTerm.Or(xs)                      => xs.toList.sorted.foreach(reachBool)
      case BTerm.Iff(x, y)                   => reachBool(x); reachBool(y)
    defined += Right(b)

  stateOrder += slotId(Slot.Len)
  reach(Right(property))
  while steps.size < stateOrder.size do
    val s = stateOrder.find(x => !steps.contains(x)).get
    val n = next(s)
    steps(s) = n
    reach(n)

  /** The state variables in the order of the predicate's arguments. */
  private val order: List[Int] = stateOrder.toList.sortBy(s => slots(s) match
    case Slot.Len        => (0, 0, 0)
    case Slot.Acc(a)     => (1, letterOf(a).getOrElse(letters), s)
    case Slot.Prev(k, l) => (2, k, l)
    case _               => (3, 0, s))

  private def letterOf(a: Int): Option[Int] = atoms(a) match
    case Atom.Gate(b, One) => bools(b) match
      case BTerm.Letters(s) if s.size == 1 => Some(s.head)
      case _                               => None
    case _ => None

  private val names: Map[Int, String] = order.map(s => s -> (slots(s) match
    case Slot.Len        => "len"
    case Slot.Acc(a)     => letterOf(a).fold(s"c$s")(l => s"n$l")
    case Slot.Prev(k, l) => s"p${k}_$l"
    case _               => s"x$s")).toMap

  /** (name, sort) of every state variable. */
  val state: List[(String, String)] = order.map(s => (names(s), if isIntSlot(s) then "Int" else "Bool"))

  /** Two sums are multiplied somewhere. */
  val nonlinear: Boolean = defined.exists { case Left(a) => atoms(a).isInstanceOf[Atom.Mul]; case _ => false }

  // -- running it -----------------------------------------------------------------------------------------

  /** Values at one instant: the state (missing variables are 0 or false) and the letter. */
  private final class Eval(st: Map[Int, BigInt], letter: Int):
    private val ia = mutable.HashMap.empty[Int, BigInt]
    private val ba = mutable.HashMap.empty[Int, Boolean]
    def int(x: Lin): BigInt = x.cs.foldLeft(x.k) { case (acc, (a, c)) => acc + c * atomValue(a) }
    def atomValue(a: Int): BigInt = ia.getOrElseUpdate(a, atoms(a) match
      case Atom.State(s)     => st.getOrElse(s, BigInt(0))
      case Atom.Gate(b, x)   => if bool(b) then (if x == One then BigInt(1) else atomValue(x)) else BigInt(0)
      case Atom.Pick(b, x)   => if bool(b) then int(x) else BigInt(0)
      case Atom.Mod(x, m)    => int(x).mod(m)
      case Atom.Div(x, m)    => floorDiv(int(x), m)
      case Atom.Mul(x, y)    => atomValue(x) * atomValue(y))
    def bool(b: Int): Boolean = ba.getOrElseUpdate(b, bools(b) match
      case BTerm.Const(v)   => v
      case BTerm.Letters(s) => s(letter)
      case BTerm.State(s)   => st.getOrElse(s, BigInt(0)) != 0
      case BTerm.Ge(x)      => int(x) >= 0
      case BTerm.Eq(x)      => int(x) == 0
      case BTerm.Not(x)     => !bool(x)
      case BTerm.And(xs)    => xs.forall(bool)
      case BTerm.Or(xs)     => xs.exists(bool)
      case BTerm.Iff(x, y)  => bool(x) == bool(y))

  /** One instant: whether the property holds, and the state after it (Booleans as 0 and 1). */
  private def run(st: Map[Int, BigInt], letter: Int): (Boolean, Map[Int, BigInt]) =
    val e = Eval(st, letter)
    (e.bool(property), order.map(s => s -> (steps(s) match
      case Left(x)  => e.int(x)
      case Right(b) => if e.bool(b) then BigInt(1) else BigInt(0))).toMap)

  /** Whether the property holds after every nonempty prefix of the word (letters by index). */
  def holdsOn(word: Seq[Int]): List[Boolean] =
    word.scanLeft((true, Map.empty[Int, BigInt]))((acc, l) => run(acc._2, l)).tail.map(_._1).toList

  /** A shortest word whose last letter breaks the property, by breadth-first search over the states. With maxSteps, the
    * search ends after this many letters read in all, and not after a time, so that it always gives the same answer. */
  def shortestViolation(maxStates: Int = 200000, maxLength: Int = 400, seconds: Double = 60.0,
      maxSteps: Option[Int] = None): Option[List[Int]] =
    val start = Map.empty[Int, BigInt]
    var level = List((start, List.empty[Int]))
    val seen = mutable.HashSet(start)
    val until = System.nanoTime() + (seconds * 1e9).toLong
    var steps = 0
    def goOn = maxSteps.fold(System.nanoTime() < until)(steps < _)
    var n = 0
    while level.nonEmpty && goOn && n < maxLength && (maxSteps.isDefined || seen.size < maxStates) do
      val after = mutable.ListBuffer.empty[(Map[Int, BigInt], List[Int])]
      for (st, w) <- level; l <- 0 until letters if goOn do
        steps += 1
        val (ok, st2) = run(st, l)
        if !ok then return Some((l :: w).reverse)
        if seen.add(st2) then after += ((st2, l :: w))
      level = after.toList
      n += 1
    None

  /** The integer state variables before and after each letter of the word. */
  def integerStates(word: Seq[Int]): List[Map[String, Int]] =
    word.scanLeft(Map.empty[Int, BigInt])((st, l) => run(st, l)._2).toList.map(st =>
      order.filter(isIntSlot).map(s => names(s) -> st.getOrElse(s, BigInt(0)).toInt).toMap)

  // -- output -----------------------------------------------------------------------------------------------

  /** Terms as text: SMT-LIB or Lustre. Compound terms have names (aux) and are read by name. */
  private final class Syntax(smt: Boolean):
    def num(k: BigInt): String =
      if k >= 0 then k.toString else if smt then s"(- ${-k})" else s"(0 - ${-k})"
    def app(op: String, xs: List[String]): String =
      if xs.length == 1 then xs.head
      else if smt then s"($op ${xs.mkString(" ")})"
      else xs.mkString("(", s" $op ", ")")
    def iteS(c: String, t: String, e: String): String = if smt then s"(ite $c $t $e)" else s"(if $c then $t else $e)"
    def lin(x: Lin): String =
      val parts = x.cs.toList.sortBy(_._1).map((a, c) => if c == 1 then atomRef(a) else app("*", List(num(c), atomRef(a))))
      app("+", if x.k == 0 && parts.nonEmpty then parts else parts :+ num(x.k))
    def atomRef(a: Int): String = atoms(a) match
      case Atom.State(s) => names(s)
      case Atom.Gate(b, One) => iteS(boolRef(b), "1", "0")
      case Atom.Mod(_, _) => s"r$a"
      case Atom.Div(_, _) => s"q$a"
      case _              => s"g$a"
    def boolRef(b: Int): String = bools(b) match
      case BTerm.Const(v)   => v.toString
      case BTerm.State(s)   => names(s)
      case BTerm.Letters(s) => app("or", s.toList.sorted.map(l => if smt then s"(= sym $l)" else s"(S = $l)"))
      case BTerm.Not(x)     => s"(not ${boolRef(x)})"
      case _                => s"b$b"
    def boolBody(b: Int): String = bools(b) match
      case BTerm.Ge(x)     => if smt then s"(>= ${lin(x)} 0)" else s"(${lin(x)} >= 0)"
      case BTerm.Eq(x)     => if smt then s"(= ${lin(x)} 0)" else s"(${lin(x)} = 0)"
      case BTerm.And(xs)   => app("and", xs.toList.sorted.map(boolRef))
      case BTerm.Or(xs)    => app("or", xs.toList.sorted.map(boolRef))
      case BTerm.Iff(x, y) => app("=", List(boolRef(x), boolRef(y)))
      case _               => boolRef(b)
    def term(t: Term): String = t.fold(lin, boolRef)

    /** The named terms: (name, sort, definitions). */
    def aux: List[(String, String, List[String])] = defined.toList.flatMap {
      case Left(a) => atoms(a) match
        case Atom.Gate(b, x) if x != One => List((s"g$a", "Int", List(define(s"g$a", iteS(boolRef(b), atomRef(x), "0")))))
        case Atom.Pick(b, x) => List((s"g$a", "Int", List(define(s"g$a", iteS(boolRef(b), lin(x), "0")))))
        case Atom.Mul(x, y)  => List((s"g$a", "Int", List(define(s"g$a", app("*", List(atomRef(x), atomRef(y)))))))
        case Atom.Mod(x, m)  =>
          if smt then List((s"r$a", "Int", Nil), (s"r${a}_q", "Int", division(x, m, s"r${a}_q", s"r$a")))
          else List((s"r$a", "Int", List(define(s"r$a", s"(${lin(x)} mod $m)"))))
        case Atom.Div(x, m) =>
          if smt then List((s"q$a", "Int", Nil), (s"q${a}_r", "Int", division(x, m, s"q$a", s"q${a}_r")))
          else List((s"q$a", "Int", List(define(s"q$a", s"(${lin(x)} div $m)"))))
        case _ => Nil
      case Right(b) => bools(b) match
        case BTerm.Ge(_) | BTerm.Eq(_) | BTerm.And(_) | BTerm.Or(_) | BTerm.Iff(_, _) =>
          List((s"b$b", "Bool", List(define(s"b$b", boolBody(b)))))
        case _ => Nil
    }
    private def division(x: Lin, m: BigInt, q: String, r: String): List[String] =
      List(s"(= ${lin(x)} (+ (* $m $q) $r))", s"(<= 0 $r)", s"(< $r $m)")
    def define(v: String, rhs: String): String = if smt then s"(= $v $rhs)" else s"$v = $rhs;"

  /** Auxiliary variables and constraints of one step in SMT-LIB, with x' for the state after it (as Chc.step). */
  lazy val step: (List[(String, String)], List[String]) =
    val syn = Syntax(true)
    val aux = syn.aux
    ((("sym", "Int")) :: aux.map((v, s, _) => (v, s)),
      List("(<= 0 sym)", s"(< sym $letters)") ++ aux.flatMap(_._3) ++
        order.map(s => s"(= |${names(s)}'| ${syn.term(steps(s))})"))

  /** Clauses that are satisfiable iff the property holds at every instant. Lemmas are facts about the state,
    * proved inductive beforehand and assumed before each step. */
  def smtlib(lemmas: Seq[String] = Nil): String =
    val (aux, defs) = step
    def decl(vs: List[(String, String)]) = vs.map((v, s) => s"($v $s)").mkString(" ")
    val old = state.map(_._1).mkString(" ")
    val primed = state.map((v, s) => (s"|$v'|", s))
    val init = state.map((v, s) => s"(= $v ${if s == "Bool" then "false" else "0"})").mkString(" ")
    val body = s"(Inv $old)" :: (lemmas.toList ++ defs)
    val vars = decl(state ++ primed ++ aux)
    List(
      "(set-logic HORN)",
      "; Inv holds before every instant; at no instant is the property false.",
      s"(declare-fun Inv (${state.map(_._2).mkString(" ")}) Bool)",
      s"(assert (forall (${decl(state)}) (=> (and $init true) (Inv $old))))",
      s"(assert (forall ($vars)\n  (=> (and ${body.mkString("\n           ")})\n      (Inv ${primed.map(_._1).mkString(" ")}))))",
      s"(assert (forall ($vars)\n  (=> (and ${body.mkString("\n           ")}\n           (not ${Syntax(true).boolRef(property)}))\n      false)))",
      "(check-sat)").mkString("", "\n", "\n")

  /** The system as one Lustre node over the stream S of letters by index. The lemmas are extra checks. */
  def lustre(lemmas: Seq[String] = Nil): String =
    val syn = Syntax(false)
    val aux = syn.aux
    val sort = Map("Int" -> "int", "Bool" -> "bool")
    val locals = state.flatMap((v, s) => List(s"$v: ${sort(s)};", s"${v}_n: ${sort(s)};")) ++
      aux.map((v, s, _) => s"$v: ${sort(s)};")
    val equations = order.flatMap { s =>
      val v = names(s)
      List(s"$v = ${if isIntSlot(s) then "0" else "false"} -> pre(${v}_n);", s"${v}_n = ${syn.term(steps(s))};")
    } ++ aux.flatMap(_._3)
    (List("node top (S: int) returns ();", s"(*@contract assume 0 <= S and S < $letters; *)", "var") ++
      locals.map("  " + _) ++ List("let") ++ equations.map("  " + _) ++ lemmas.map(l => s"  check $l;") ++
      List(s"  check ${syn.boolRef(property)};", "tel", "")).mkString("\n")

object Horn:
  /** Stands for the constant 1 in a Gate. */
  private val One = -1
  /** A case split over a sum of more atoms than this is one atom; otherwise it is split over the sum, which nested
    * case splits would double again and again. */
  private val MaxGated = 8

  /** A linear combination of atoms plus k. */
  private final case class Lin(k: BigInt, cs: Map[Int, BigInt] = Map.empty)

  private enum Atom:
    case State(slot: Int)
    /** The atom where b holds, else 0; the indicator of b for the atom One. */
    case Gate(b: Int, atom: Int)
    /** x where b holds, else 0, for a long x. */
    case Pick(b: Int, x: Lin)
    case Mod(x: Lin, m: BigInt)
    case Div(x: Lin, m: BigInt)
    case Mul(x: Int, y: Int)

  private enum BTerm:
    case Const(v: Boolean)
    case State(slot: Int)
    /** The letter of the instant is one of these. */
    case Letters(s: Set[Int])
    /** x >= 0 and x = 0. */
    case Ge(x: Lin)
    case Eq(x: Lin)
    case Not(x: Int)
    case And(xs: Set[Int])
    case Or(xs: Set[Int])
    case Iff(x: Int, y: Int)

  private enum Slot:
    case Len
    case Acc(atom: Int)
    case Prev(back: Int, letter: Int)
    case Last(id: Int, int: Boolean)
    case Older(slot: Int)

  private type Term = Either[Lin, Int]

  private def floorDiv(a: BigInt, b: BigInt): BigInt = (a - a.mod(b.abs)) / b.abs * b.signum
