package raspv.variants

import java.nio.file.{Files, Path}
import scala.collection.immutable.ListMap
import scala.collection.mutable

/** Runs programs in the original RASP on whole words, as the authors' interpreter does: every s-op has a value at
  * every position, and selectors may look ahead. `Rasp` reads the same language as acceptors for the solvers; this
  * file shares with it only the values and their arithmetic. Numbers are exact, where the original's are floats. */
object RaspRun:
  import RaspSyntax.{Expr, Stmt}
  import Rasp.{Q, RV, PyError, int, numeric, same, truthy, comparison, arithmetic}
  import RV.{Str, Bool}

  /** One word, with the values computed so far. */
  private final class Word(val tokens: IndexedSeq[String], size: Int):
    val n = tokens.length
    val sops = new Array[Array[RV]](size)
    val selectors = new Array[Array[Boolean]](size) // n rows (queries) of n keys

  private final class Sop(val id: Int, compute: Word => Array[RV]):
    def on(w: Word): Array[RV] =
      if w.sops(id) == null then
        val r = compute(w)
        val texts = r.count(_.isInstanceOf[Str])
        if texts != 0 && texts != r.length then throw PyError("texts and numbers in one s-op")
        w.sops(id) = r
      w.sops(id)
  private final class Tree(val id: Int, compute: Word => Array[Boolean]):
    def on(w: Word): Array[Boolean] =
      if w.selectors(id) == null then w.selectors(id) = compute(w)
      w.selectors(id)

  private enum V:
    case Atom(v: RV)
    case ListV(xs: List[V])
    case DictV(xs: ListMap[RV, (RV, V)])
    case Fun(name: String, arity: Int, call: List[V] => V)
    case S(s: Sop)
    case Selector(t: Tree)
    /** The result of applying an s-op to an example input. */
    case Nothing
  import V.*

  private final class Env(parent: Option[Env], reserved: Set[String] = Set.empty):
    val vars = mutable.HashMap.empty[String, V]
    def get(n: String): Option[V] = vars.get(n).orElse(parent.flatMap(_.get(n)))
    def set(n: String, v: V): Unit =
      if reserved(n) || Rasp.Reserved(n) then throw VariantError(s"RASP reserves the name '$n'")
      vars(n) = v

  /** A value as programs in different languages write it: True and 1 are the same. */
  def show(v: RV): String = v match
    case Str(s) => s
    case x      => numeric(x).fold("ERROR")(_.toString)

  /** The values of an s-op at all positions; a word on which the original stops with an error has the value ERROR
    * at all of them. */
  def parse(source: String, output: Option[String] = None, symbols: Option[String] = None, maxLength: Option[Int] = None,
      dir: Path = Path.of(".")): Transducer =
    val text = symbols.orElse("(?m)^\\s*#\\s*alphabet:(.*)$".r.findFirstMatchIn(source).map(_.group(1)))
      .getOrElse(throw VariantError("RASP has no fixed alphabet: pass --alphabet \"a b\" or add the comment # alphabet: a b"))
    val reader = Reader(dir)
    val out = reader.read(source, output)
    val (names, letters) = Rasp.alphabet(text).unzip
    Transducer(names, maxLength, w =>
      try out.on(Word(w, reader.size)).iterator.map(show).toVector
      catch case _: PyError => Vector.fill(w.length)("ERROR"), letters)

  private final class Reader(dir: Path):
    private var count = 0
    def size: Int = count
    private def fail(m: String) = throw VariantError(m)
    private def sop(f: Word => Array[RV]): Sop = { count += 1; Sop(count - 1, f) }
    private def tree(f: Word => Array[Boolean]): Tree = { count += 1; Tree(count - 1, f) }

    private def constant(v: RV) = sop(w => Array.fill(w.n)(v))
    private def map1(a: Sop)(f: RV => RV) = sop { w => val x = a.on(w); Array.tabulate(w.n)(i => f(x(i))) }
    private def map2(a: Sop, b: Sop)(f: (RV, RV) => RV) = sop { w =>
      val (x, y) = (a.on(w), b.on(w)); Array.tabulate(w.n)(i => f(x(i), y(i))) }
    private def compared(k: Sop, q: Sop, op: String) = tree { w =>
      val (x, y) = (k.on(w), q.on(w))
      Array.tabulate(w.n * w.n)(c => comparison(op, x(c % w.n), y(c / w.n))) }
    private def both(a: Tree, b: Tree) = tree { w => val (x, y) = (a.on(w), b.on(w)); Array.tabulate(x.length)(c => x(c) && y(c)) }
    private def either(a: Tree, b: Tree) = tree { w => val (x, y) = (a.on(w), b.on(w)); Array.tabulate(x.length)(c => x(c) || y(c)) }
    private def width(t: Tree) = sop { w =>
      val x = t.on(w)
      Array.tabulate(w.n) { i => var m = 0; var j = 0; while j < w.n do { if x(i * w.n + j) then m += 1; j += 1 }; int(m) } }
    private def aggregate(t: Tree, value: Sop, default: RV): Sop = sop { w =>
      val (x, v) = (t.on(w), value.on(w))
      Array.tabulate(w.n) { i =>
        val js = (0 until w.n).filter(j => x(i * w.n + j))
        if js.isEmpty then default
        else if js.length == 1 then v(js.head)
        else if v.forall(_.isInstanceOf[Str]) || v.forall(_.isInstanceOf[Bool]) then throw PyError("the average of several texts or Booleans")
        else RV.Num(js.map(j => numeric(v(j)).get).reduce(_ + _) / Q(js.length), true) } }
    private def indicator(s: Sop) = map1(s)(v => int(if truthy(v) then 1 else 0))

    private val indices = sop(w => Array.tabulate(w.n)(i => int(i)))
    private val tokens = sop(w => Array.tabulate(w.n)(i => Str(w.tokens(i))))
    private val length = sop(w => Array.fill(w.n)(int(w.n)))
    private val always = tree(w => Array.fill(w.n * w.n)(true))
    private val yes = constant(int(1))
    private val zero = constant(int(0))

    private def lift(v: V): Sop = v match
      case S(s)        => s
      case Atom(a)     => constant(a)
      case Selector(_) => fail("a selector is used where an s-op is expected")
      case _           => fail("a list, dict or function is used where an s-op is expected")
    private def selector(v: V): Tree = v match
      case Selector(t) => t
      case _           => fail("expected a selector")
    private def plain(v: V): RV = v match
      case Atom(a) => a
      case _       => fail("expected a number, a text, True or False")
    private def python[A](f: => A): A = try f catch case e: PyError => fail(e.getMessage)
    private def isSop(v: V) = v.isInstanceOf[S]
    private def holds(v: V): Boolean = v match
      case Atom(a)   => truthy(a)
      case ListV(xs) => xs.nonEmpty
      case DictV(xs) => xs.nonEmpty
      case _         => fail("expected a value")
    private def choose(c: V, y: => V, n: => V): V = c match
      case Selector(_) => fail("a selector as a condition")
      case S(s)        =>
        val (a, b) = (lift(y), lift(n))
        S(sop { w => val (t, x, z) = (s.on(w), a.on(w), b.on(w)); Array.tabulate(w.n)(i => if truthy(t(i)) then x(i) else z(i)) })
      case _           => if holds(c) then y else n

    private def operate(op: String, a: V, b: V): V = (op, a, b) match
      case (_, Nothing, _) | (_, _, Nothing)              => Nothing
      case ("and" | "or", Selector(x), Selector(y))       => Selector(if op == "and" then both(x, y) else either(x, y))
      case (_, _: Selector, _) | (_, _, _: Selector)      => fail(s"cannot apply '$op' to a selector and another value")
      case ("and" | "or", _, _) if isSop(a) || isSop(b)   => S(map2(lift(a), lift(b))((x, y) =>
        Bool(if op == "and" then truthy(x) && truthy(y) else truthy(x) || truthy(y))))
      case ("and", _, _)                                  => if holds(a) then b else a
      case ("or", _, _)                                   => if holds(a) then a else b
      case ("+", ListV(xs), ListV(ys))                    => ListV(xs ++ ys)
      case _ if isSop(a) || isSop(b)                      => S(map2(lift(a), lift(b))(arithmetic(op, _, _)))
      case (_, Atom(x), Atom(y))                          => Atom(python(arithmetic(op, x, y)))
      case _                                              => fail(s"cannot apply '$op' to these values")

    private def items(v: V): List[V] = v match
      case ListV(xs) => xs
      case DictV(xs) => xs.values.map(x => Atom(x._1)).toList
      case _         => fail("expected a list or a dict to loop over")
    private def key(v: RV): RV = numeric(v).fold(v)(q => RV.Num(q, false))
    private def bind(env: Env, names: List[String], v: V): Unit =
      if names.length == 1 then env.set(names.head, v)
      else
        val parts = v match
          case Atom(Str(s)) => s.map(c => Atom(Str(c.toString))).toList
          case _            => items(v)
        if parts.length != names.length then fail(s"${names.length} names for ${parts.length} values")
        names.zip(parts).foreach(env.set)
    private def dict(xs: List[(V, V)]): V = DictV(xs.foldLeft(ListMap.empty[RV, (RV, V)]) { case (m, (k, v)) =>
      val a = plain(k)
      m.updated(key(a), (m.get(key(a)).fold(a)(_._1), v)) })

    private def index(x: V, i: V): V = (x, i) match
      case (DictV(d), Atom(a)) => d.getOrElse(key(a), fail(s"index [$a] not in dict"))._2
      case (DictV(d), S(s))    =>
        val values = d.map((k, v) => k -> plain(v._2))
        S(map1(s)(v => values.getOrElse(key(v), throw PyError("a key that is not in the dict"))))
      case (ListV(_) | Atom(Str(_)), _) =>
        val xs = x match
          case ListV(ys) => ys
          case _         => plain(x).asInstanceOf[Str].s.map(c => Atom(Str(c.toString))).toList
        def at(v: RV): V = v match
          case RV.Num(q, false) if q.isInt && q < Q(xs.length) && q >= Q(-xs.length) => xs((if q < Q.Zero then q + Q(xs.length) else q).n.toInt)
          case Bool(b)          => at(int(if b then 1 else 0))
          case _                => throw PyError("a list index out of range, or not an integer")
        i match
          case Atom(a) => python(at(a))
          case S(s)    => S(map1(s)(v => plain(at(v))))
          case _       => fail("a list index must be an integer or an s-op")
      case (S(s), Atom(a)) => numeric(a) match
        case Some(q) if q.isInt =>
          val where = if q >= Q.Zero then constant(a) else map2(length, constant(a))(arithmetic("+", _, _))
          S(aggregate(compared(indices, where, "=="), s, int(0)))
        case _ => fail("an index into an s-op must be an integer")
      case (Nothing, _) => Nothing
      case _ => fail("only lists, dicts, texts and s-ops have an index")

    private val library: Map[String, V] =
      def fun(n: String, k: Int)(f: List[V] => V) = n -> (Fun(n, k, f): V)
      def focus(t: Tree) = map2(aggregate(t, yes, int(0)), zero)(arithmetic(">", _, _))
      def equal(a: V, b: V) = lift(operate("==", a, b))
      def marked(s: V, v: V, op: String): Sop =
        val (x, y) = (lift(s), lift(v))
        val other = focus(both(compared(x, y, "=="), compared(indices, indices, op)))
        sop { w => val (a, b, o) = (x.on(w), y.on(w), other.on(w)); Array.tabulate(w.n)(i => Bool(same(a(i), b(i)) && !truthy(o(i)))) }
      Map(
        "full_s" -> Selector(always), "length" -> S(length),
        fun("selector_width", 1)(a => S(width(selector(a(0))))),
        fun("has_focus", 1)(a => S(focus(selector(a(0))))),
        fun("count", 2) { a =>
          val e = equal(a(0), a(1))
          S(sop { w => val m = e.on(w).count(truthy); Array.fill(w.n)(int(m)) }) },
        fun("contains", 2) { a =>
          val e = equal(a(0), a(1))
          S(sop { w => val m = e.on(w).exists(truthy); Array.fill(w.n)(Bool(m)) }) },
        fun("max", 2)(a => choose(operate(">", a(0), a(1)), a(0), a(1))),
        fun("min", 2)(a => choose(operate("<", a(0), a(1)), a(0), a(1))),
        fun("average", 1)(a => S(aggregate(always, lift(a(0)), int(0)))),
        fun("load_from_location", 2)(a => S(aggregate(compared(indices, lift(a(1)), "=="), lift(a(0)), int(0)))),
        fun("shift", 3)(a => S(aggregate(compared(lift(operate("+", S(indices), a(1))), indices, "=="), lift(a(0)), plain(a(2))))),
        fun("mark_last_instance", 2)(a => S(marked(a(0), a(1), ">"))),
        fun("mark_first_instance", 2)(a => S(marked(a(0), a(1), "<"))),
        fun("select_from_last", 2)(a => Selector(compared(marked(a(0), a(1), ">"), constant(Bool(true)), "=="))),
        fun("select_from_first", 2)(a => Selector(compared(marked(a(0), a(1), "<"), constant(Bool(true)), "=="))),
        fun("sort", 2) { a =>
          val k = lift(a(1))
          val earlier = either(compared(k, k, "<"), both(compared(k, k, "=="), compared(indices, indices, "<")))
          S(aggregate(compared(width(earlier), indices, "=="), lift(a(0)), int(0))) },
        fun("select_next_identical", 1) { a =>
          val s = lift(a(0))
          val m = width(both(compared(s, s, "=="), compared(indices, indices, "<")))
          Selector(both(compared(s, s, "=="), compared(m, map2(m, yes)(arithmetic("+", _, _)), "=="))) })

    private var depth = 0
    private def eval(e: Expr, env: Env): V =
      def all(xs: List[Expr]) = xs.map(eval(_, env))
      def loop[A](names: List[String], over: Expr)(f: Env => A): List[A] = items(eval(over, env)).map { v =>
        val inner = Env(Some(env))
        bind(inner, names, v)
        f(inner) }
      e match
        case Expr.Str(s)      => Atom(Str(s))
        case Expr.Num(t)      => t.split('.') match
          case Array(a, b) => Atom(RV.Num(Q(BigInt(a + b), BigInt(10).pow(b.length)), true))
          case _           => Atom(int(BigInt(t)))
        case Expr.Var(n)      => env.get(n).getOrElse(fail(s"undefined variable '$n'"))
        case Expr.Index(x, i) => index(eval(x, env), eval(i, env))
        case Expr.Call(f, args) => eval(f, env) match
          case Fun(n, k, call) =>
            val xs = all(args)
            if xs.length != k then fail(s"$n needs $k arguments, got ${xs.length}")
            depth += 1
            if depth > 200 then fail(s"$n calls itself too often")
            val r = call(xs)
            depth -= 1
            r
          case S(_) | Selector(_) | Nothing => Nothing
          case _ => fail("only functions can be called")
        case Expr.Unary(op, x) => (op, eval(x, env)) match
          case (_, Nothing)            => Nothing
          case ("not", Selector(t))    => Selector(tree { w => t.on(w).map(!_) })
          case (_, _: Selector)        => fail(s"cannot apply '$op' to a selector")
          case ("len", ListV(xs))      => Atom(int(xs.length))
          case ("len", _)              => fail("len of something that is not a list")
          case ("indicator", S(s))     => S(indicator(s))
          case ("indicator", _)        => fail("indicator needs an s-op")
          case ("not", S(s))           => S(map1(s)(v => Bool(!truthy(v))))
          case ("not", v)              => Atom(Bool(!holds(v)))
          case ("round", v)            =>
            def round(x: RV) = int(numeric(x).getOrElse(throw PyError("round of a text")).round)
            v match
              case S(s) => S(map1(s)(round))
              case _    => Atom(python(round(plain(v))))
          case (_, v)                  => // + and - of a text are errors
            def signed(x: RV) = arithmetic(op, int(0), x)
            v match
              case S(s) => S(map1(s)(signed))
              case _    => Atom(python(signed(plain(v))))
        case Expr.Binary("in", l, r) => (eval(l, env), eval(r, env)) match
          case (Nothing, _) | (_, Nothing) => Nothing
          case (S(s), ListV(xs))    => val ys = xs.map(plain); S(map1(s)(v => Bool(ys.exists(same(_, v)))))
          case (Atom(a), ListV(xs)) => Atom(Bool(xs.exists { case Atom(b) => same(a, b); case _ => false }))
          case (Atom(a), S(s))      => S(sop { w => val m = s.on(w).exists(same(a, _)); Array.fill(w.n)(Bool(m)) })
          case _                    => fail("'in' needs an s-op or a value on the left, and a list or an s-op on the right")
        case Expr.Binary(op, l, r) => operate(op, eval(l, env), eval(r, env))
        case Expr.If(y, c, n)      =>
          val cond = eval(c, env)
          choose(cond, eval(y, env), eval(n, env))
        case Expr.Select(k, q, op) => Selector(compared(lift(eval(k, env)), lift(eval(q, env)), op))
        case Expr.Aggregate(s, v, d) =>
          val (sel, value) = (eval(s, env), eval(v, env))
          S(aggregate(selector(sel), lift(value), d.fold(int(0))(x => plain(eval(x, env)))))
        case Expr.ListOf(xs)       => ListV(all(xs))
        case Expr.DictOf(xs)       => dict(xs.map((k, v) => (eval(k, env), eval(v, env))))
        case Expr.ListComp(v, names, over)    => ListV(loop(names, over)(eval(v, _)))
        case Expr.DictComp(k, v, names, over) => dict(loop(names, over)(e => (eval(k, e), eval(v, e))))
        case Expr.Range(xs)        =>
          all(xs).map { case Atom(RV.Num(q, false)) => q.n; case Atom(Bool(b)) => BigInt(if b then 1 else 0); case _ => fail("range needs integers") } match
            case List(n)       => ListV((BigInt(0) until n).map(x => Atom(int(x))).toList)
            case List(a, b)    => ListV((a until b).map(x => Atom(int(x))).toList)
            case List(a, b, c) if c != 0 => ListV((a until b by c).map(x => Atom(int(x))).toList)
            case _             => fail("range needs 1, 2 or 3 integers")
        case Expr.Zip(xs)          =>
          val ls = all(xs).map { case ListV(l) => l; case _ => fail("zip needs lists") }
          if ls.exists(_.length != ls.head.length) then fail("zip of lists of different lengths")
          ListV(ls.transpose.map(ListV(_)))

    private val base: Env =
      val e = Env(None)
      def parsed(kind: String, exact: String)(v: RV): RV =
        val s = v.asInstanceOf[Str].s
        if s.matches(exact) then
          val (a, b) = s.dropWhile(c => c == '+' || c == '-').split('.') match
            case Array(a, b) => (a, b)
            case xs          => (xs(0), "")
          RV.Num(Q(BigInt(a + b) * (if s.startsWith("-") then -1 else 1), BigInt(10).pow(b.length)), kind == "float")
        else if s.exists(_.isDigit) || s.matches("(?i)[+-]?(inf|infinity|nan)") then throw VariantError(s"tokens_$kind of the symbol '$s'")
        else throw PyError(s"$kind of the symbol '$s'")
      e.vars ++= library
      e.vars ++= List("True" -> Atom(Bool(true)), "False" -> Atom(Bool(false)), "indices" -> S(indices), "tokens_str" -> S(tokens),
        "tokens_asis" -> S(tokens), "tokens" -> S(tokens), "tokens_bool" -> S(constant(Bool(true))),
        "tokens_int" -> S(map1(tokens)(parsed("int", "[+-]?[0-9]+"))),
        "tokens_float" -> S(map1(tokens)(parsed("float", "[+-]?[0-9]+(\\.[0-9]*)?"))))
      e
    private val reserved = base.vars.keySet.toSet - "tokens"

    private def run(s: Stmt, env: Env, assigned: List[(String, V)] => Unit, folder: Path): Unit =
      def at[A](line: Int)(f: => A): A = try f catch
        case e: VariantError if !e.getMessage.startsWith("line ") => throw VariantError(s"line $line: ${e.getMessage}")
        case _: StackOverflowError => throw VariantError(s"line $line: too deeply nested")
      s match
        case Stmt.Eval(line, e) => at(line)(eval(e, env))
        case Stmt.Assign(line, names, values) => at(line) {
          val vs = values.map(eval(_, env))
          bind(env, names, if vs.length == 1 then vs.head else ListV(vs))
          assigned(names.map(n => n -> env.vars(n))) }
        case Stmt.Def(line, name, params, body, result) => at(line) {
          val f: V = Fun(name, params.length, args =>
            val inner = Env(Some(env))
            params.zip(args).foreach(inner.set)
            body.foreach(run(_, inner, _ => (), folder))
            val rs = result.map(eval(_, inner))
            if rs.length == 1 then rs.head else ListV(rs))
          env.set(name, f)
          assigned(List(name -> f)) }
        case Stmt.For(line, names, over, body) => at(line) {
          for v <- items(eval(over, env)) do
            bind(env, names, v)
            body.foreach(run(_, env, assigned, folder)) }
        case Stmt.Load(line, file) => at(line) {
          val path = folder.resolve(file + ".rasp")
          if !Files.isRegularFile(path) then fail(s"no file $path")
          depth += 1
          if depth > 50 then fail("files that load each other")
          // Names that start with _ stay private to the file.
          val inner = Env(Some(base), reserved)
          RaspSyntax.parse(Files.readString(path)).foreach(run(_, inner,
            xs => { val public = xs.filterNot(_._1.startsWith("_")); public.foreach(env.set); assigned(public) }, path.toAbsolutePath.getParent))
          depth -= 1 }

    def read(source: String, output: Option[String]): Sop =
      val env = Env(Some(base), reserved)
      var last = Option.empty[String]
      RaspSyntax.parse(source).foreach {
        case s: Stmt.Load => run(s, env, _ => (), dir)
        case s            => run(s, env, _.foreach { case (n, _: S) => last = Some(n); case _ => }, dir)
      }
      val name = output.orElse(last).getOrElse(fail("the program assigns no s-op; pass --output NAME"))
      env.get(name) match
        case Some(S(s)) => s
        case Some(_)    => fail(s"'$name' is not an s-op")
        case None       => fail(s"the program has no s-op '$name'")
