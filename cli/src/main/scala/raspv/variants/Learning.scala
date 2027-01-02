package raspv.variants

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.collection.immutable.ListMap
import scala.collection.mutable
import raspv.Cli
import raspv.util.Json

/** `raspv rasp learn` and `raspv rasp synthesize`: the learner of Synthesis.scala, and the loop that verifies its
  * programs against a reference and learns from the counterexamples. */
object Learning:
  final case class Options(dialect: Synthesis.Dialect, data: String, alphabet: String, out: String, seed: Int, effort: Int,
      grow: Boolean = false)

  enum Verdict:
    /** Equivalent on words of every length. */
    case Proved
    /** The solver did not answer; no difference on the words of up to so many letters. */
    case ProvedUpTo(length: Int)
    case Refuted(word: List[String])
    case Unknown

  /** The n shortest words; with one letter, not up to n letters long. */
  private def short(letters: List[String], n: Int) = VariantCli.words(letters).take(n).takeWhile(_.length <= 40)

  /** At most n further words on which the program and the reference differ, half of them from each side if there are:
    * short words, and the shortest samples that the reference accepts after one to three random edits. */
  def further(letters: List[String], samples: Seq[(Seq[String], Boolean)], witness: Seq[String], seed: Int, n: Int,
      reference: List[String] => Boolean, program: Vector[String] => Boolean): List[(Vector[String], Boolean)] =
    val known = mutable.HashSet.from(samples.iterator.map(_._1.toVector)) += witness.toVector
    val random = scala.util.Random(seed)
    val accepted = samples.iterator.filter(_._2).map(_._1.toVector).toVector.sortBy(_.length).take(100)
    def edited(w: Vector[String]) =
      val i = random.nextInt(w.length + 1)
      val x = letters(random.nextInt(letters.length))
      random.nextInt(3) match
        case 0 => w.patch(i, Nil, 1)
        case 1 => w.patch(i, List(x), 1)
        case _ => w.patch(i, List(x), 0)
    val near = if accepted.isEmpty then Iterator.empty else Iterator.fill(2000) {
      (0 to random.nextInt(3)).foldLeft(accepted(random.nextInt(accepted.length)))((w, _) => edited(w)) }
    def wrong(ws: Iterator[Vector[String]]) = ws.filter(w => w.nonEmpty && known.add(w)).map(w => (w, reference(w.toList)))
      .filter((w, l) => program(w) != l).toList
    def some(all: List[(Vector[String], Boolean)], n: Int) =
      val (yes, no) = all.partition(_._2)
      yes.take(n / 2 max (n - no.length)) ++ no.take(n - n / 2 max (n - yes.length))
    val a = some(wrong(short(letters, 1500).map(_.toVector)), n - n / 2)
    a ++ some(wrong(near), n - a.length)

  private def now() = System.nanoTime() / 1e9
  private def seconds(from: Double) = Json.num(math.round((now() - from) * 100) / 100.0)

  /** Learns a program, writes it to the file, and checks that the file, read back, means what was learned. */
  def learn(o: Options, letters: List[String], samples: Seq[(Seq[String], Boolean)], seed: Int, effort: Int, avoid: Set[Synthesis.B]):
      (Synthesis.Result, VariantCli.Loaded) =
    val r = Synthesis.learn(letters, samples, o.dialect, seed, effort, avoid, o.grow)
    o.dialect.write(Path.of(o.out), letters, r.accept)
    val p = load(o.out, o.dialect.name)
    val words = (samples.map(_._1).filter(_.nonEmpty) ++ short(letters, 1000)).toIndexedSeq
    val d = Synthesis.Words(letters, words)
    val ends = d.ends(d.value(r.accept))
    for (w, i) <- words.zipWithIndex do
      if p.accepts(w) != ((ends(i >> 6) >>> i & 1) != 0) then
        throw IllegalStateException(s"the written program does not mean what was learned, on ${w.mkString(" ")}")
    (r, p)

  private def load(file: String, dialect: String) =
    VariantCli.load(file, VariantCli.Source(None, "accept", "Out", None, dialect))

  /** Equivalence on nonempty words: the shortest words first, then the solver, then every word up to a length. */
  def decide(a: VariantCli.Loaded, b: VariantCli.Loaded, route: String, timeout: Int, maxWords: Int, maxLength: Option[Int],
      kind2: Option[String] = None, eldarica: Option[String] = None, z3: Option[String] = None): Verdict =
    if a.letters != b.letters then
      throw VariantError(s"the programs read different alphabets: ${a.letters.mkString(" ")} and ${b.letters.mkString(" ")}")
    short(a.letters, maxWords).find(w => a.accepts(w) != b.accepts(w)).map(Verdict.Refuted(_)).getOrElse {
      val dir = Files.createTempDirectory("raspv-rasp-")
      val solved =
        try
          val files = List(a -> "left.crasp", b -> "right.crasp").map { (p, name) =>
            val f = dir.resolve(name)
            Files.writeString(f, ToCrasp.show(p.crasp()))
            f.toString }
          Cli.verifyCrasp(Cli.VerifyArgs("crasp", "equivalent", files(0), Some(files(1)), timeout, route, outputRule = a.output,
            otherOutputRule = b.output, kind2 = kind2, eldarica = eldarica, z3 = z3), Cli.Out.quiet)
        finally
          Files.list(dir).forEach(f => Files.delete(f))
          Files.delete(dir)
      solved match
        case Cli.Verdict(0, _) => Verdict.Proved
        // Trusted only if the programs themselves differ on the word.
        case Cli.Verdict(2, Some(w)) if a.accepts(w) != b.accepts(w) => Verdict.Refuted(w)
        case _ => maxLength.fold(Verdict.Unknown) { n =>
          val ls = a.letters.toVector
          val r = Search.run(() => a.machine(ls, n), () => b.machine(ls, n), ls, n, _ != _, false, timeout)
          r.counterexample.map(Verdict.Refuted(_)).getOrElse(if r.complete == n then Verdict.ProvedUpTo(n) else Verdict.Unknown) }
    }

  def run(loop: Boolean, o: Options, ns: Map[String, Any]): Int =
    def num(k: String) = ns(k).asInstanceOf[Int]
    def opt(k: String) = Option(ns.getOrElse(k, null)).map(_.asInstanceOf[String])
    val letters = o.alphabet.split(",", -1).toList
    letters.find(l => !l.matches("[a-z]")).foreach(l => throw VariantError(s"the learner needs letters a to z as symbols, not '$l'"))
    if letters.distinct.length != letters.length then throw VariantError("the alphabet has a letter twice")
    o.dialect.check(letters, o.out)
    // As in C-RASP, programs are compared on nonempty words.
    val samples = mutable.ArrayBuffer.from(Cli.readDataset(o.data).filter(_._1.nonEmpty)
      .map((w, l) => (w.map(_.toString).toList: Seq[String], l)))
    samples.groupBy(_._1).find(_._2.map(_._2).distinct.length > 1).foreach((w, _) =>
      throw VariantError(s"the word ${w.mkString} has both labels"))
    if !loop then
      val start = now()
      val (r, _) = learn(o, letters, samples.toSeq, o.seed, o.effort, Set.empty)
      println(s"${if r.errors == 0 then "fits" else "exhausted"}: ${samples.length - r.errors} of ${samples.length} samples right, " +
        s"size ${Synthesis.cost(r.accept)}, ${r.features} candidates, ${math.round((now() - start) * 10) / 10.0} s")
      if r.errors > 0 then o.dialect.exhausted.foreach(System.err.println)
      return if r.errors == 0 then 0 else 2
    val reference = load(opt("reference").get, "auto")
    val log = opt("log").map(f => Files.newBufferedWriter(Path.of(f), UTF_8))
    val added = mutable.ArrayBuffer.empty[String]
    var avoid = Set.empty[Synthesis.B]
    var effort = o.effort
    var (unknown, round) = (0, 0)
    var fitted = true
    var bounded = Option.empty[(Int, Synthesis.B)] // a program without a difference up to a length
    try
      while round < num("rounds") do
        round += 1
        var start = now()
        val (r, program) = learn(o, letters, samples.toSeq, Cli.roundSeed(o.seed, round), effort, avoid)
        fitted = r.errors == 0
        val fits = if r.errors == 0 then "fits" else "exhausted"
        val record = mutable.LinkedHashMap[String, Json]("round" -> Json.num(round.toLong), "samples" -> Json.num(samples.length.toLong),
          "learn" -> Json.str(fits), "learn_seconds" -> seconds(start), "size" -> Json.num(Synthesis.cost(r.accept).toLong),
          "stage" -> Json.num(r.stage.toLong), "errors" -> Json.num(r.errors.toLong))
        start = now()
        val verdict = decide(program, reference, opt("route").get, num("timeout"), num("max_words"),
          Option(ns("max_length")).map(_.asInstanceOf[Int]), opt("kind2"), opt("eldarica"), opt("z3"))
        val shown = verdict match
          case Verdict.Proved        => "PROVED"
          case Verdict.ProvedUpTo(n) => record("no_difference_up_to") = Json.num(n.toLong); "UNKNOWN"
          case Verdict.Refuted(_)    => "REFUTED"
          case Verdict.Unknown       => "UNKNOWN"
        record("verify") = Json.str(shown)
        record("verify_seconds") = seconds(start)
        var text = shown
        var more = List.empty[(Vector[String], Boolean)]
        verdict match
          case Verdict.Refuted(w) =>
            val label = reference.accepts(w)
            record("counterexample") = Json.str(w.mkString)
            record("label") = Json.str(if label then "+" else "-")
            text += s", counterexample ${w.mkString} (${if label then "+" else "-"})"
            if num("more_words") > 0 then
              more = further(letters, samples.toSeq, w, Cli.roundSeed(o.seed, round), num("more_words"), reference.accepts, program.accepts)
              if more.nonEmpty then record("more") = Json.arr(more.map((w, l) => Json.str((if l then "+" else "-") + w.mkString))*)
          case Verdict.ProvedUpTo(n) => text += s", no difference on words of up to $n letters"
          case _ =>
        System.err.println(s"round $round: ${samples.length} samples, learn $fits (size ${Synthesis.cost(r.accept)}), $text")
        log.foreach { w => w.write(Json.dumps(Json.Obj(ListMap.from(record))) + "\n"); w.flush() }
        verdict match
          case Verdict.Proved =>
            println(s"PROVED after $round round(s); added ${added.length} counterexample(s): ${if added.isEmpty then "none" else added.mkString(", ")}")
            return 0
          case Verdict.Refuted(w) =>
            // A word that the learner has but could not fit: search more next time.
            if samples.exists(_._1 == w) then { avoid += r.accept; effort = (effort * 2) min 4 * o.effort }
            else for (x, l) <- (w, reference.accepts(w)) :: more do { samples += ((x, l)); added += x.mkString }
          case _ =>
            verdict match
              case Verdict.ProvedUpTo(n) if bounded.isEmpty => bounded = Some((n, r.accept))
              case _ =>
            avoid += r.accept
            unknown += 1
            if unknown > num("unknown_retries") || round == num("rounds") then return undecided(o, letters, unknown, bounded)
      if bounded.isDefined then return undecided(o, letters, unknown, bounded)
      if !fitted then o.dialect.exhausted.foreach(System.err.println)
      println(s"REFUTED after ${num("rounds")} round(s); added ${added.length} counterexample(s)")
      2
    finally log.foreach(_.close())

  /** Leaves the best program in the file. A bounded result is no proof, and has the exit code of UNKNOWN. */
  private def undecided(o: Options, letters: List[String], rounds: Int, bounded: Option[(Int, Synthesis.B)]): Int =
    bounded match
      case Some((n, accept)) =>
        o.dialect.write(Path.of(o.out), letters, accept)
        println(s"UNKNOWN: verification inconclusive in $rounds round(s); the program agrees with the reference on all words of up to $n letters")
      case None => println(s"UNKNOWN: verification inconclusive in $rounds round(s)")
    3
