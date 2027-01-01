package raspv

import java.nio.file.{Files, Path}
import scala.util.Random
import raspv.crasp.{Evaluator, Parser}
import raspv.variants.*
import raspv.variants.Synthesis.{B, N}
import raspv.variants.Synthesis.B.*
import raspv.variants.Synthesis.N.*

/** The learner of RASP, RASP-L and S-RASP programs: what it prints means what it evaluated, and only
  * a proof for all lengths is called PROVED. */
class SynthesisSuite extends munit.FunSuite:
  private val root = Path.of("..").toAbsolutePath.normalize
  private val dyck = root.resolve("benchmarks/learning/reference/classic/dyck-1.crasp").toString
  private val words = VariantCli.words(List("a", "b")).takeWhile(_.length <= 6).toIndexedSeq

  private def temporary[A](body: Path => A): A =
    val dir = Files.createTempDirectory("raspv-synthesis-")
    try body(dir)
    finally
      Files.list(dir).forEach(f => Files.delete(f))
      Files.delete(dir)
  private def loaded(f: Path, dialect: String = "auto") =
    VariantCli.load(f.toString, VariantCli.Source(None, "accept", "Out", None, dialect))
  private def reference = loaded(Path.of(dyck))

  /** A random program over the operations of the dialect. */
  private def random(r: Random, d: Synthesis.Dialect, depth: Int): B =
    def b(n: Int): B =
      if n == 0 then r.nextInt(4) match
        case 0 => Start
        case 1 => val m = 2 + r.nextInt(2); Mod(m, r.nextInt(m))
        case _ => Tok(r.nextInt(2))
      else r.nextInt(if d.look then 7 else 6) match
        case 0 => Not(b(n - 1))
        case 1 => And(b(n - 1), b(n - 1))
        case 2 => Or(b(n - 1), b(n - 1))
        case 3 => Prev(b(n - 1))
        case 4 => Ever(b(n - 1))
        case 5 => Cmp(List(1 + r.nextInt(2) -> c(n), -1 - r.nextInt(2) -> c(n)), r.nextInt(5) - 2, r.nextBoolean())
        case _ => Look(r.nextBoolean(), b(n - 1), b(n - 1))
    def c(n: Int): N = r.nextInt(4) match
      case 0          => Pos
      case 1 if d.own => Own
      case _          => Count(b(n - 1))
    b(depth)

  for d <- Synthesis.Dialects do
    test(s"${d.name}: a printed program, read back and translated, means what the learner evaluates") {
      val values = Synthesis.Words(List("a", "b"), words)
      temporary { dir =>
        for seed <- 1 to 60 do
          val e = random(Random(seed), d, 1 + seed % 3)
          val f = dir.resolve(s"p.${d.extension}")
          Files.writeString(f, d.print(List("a", "b"), e))
          val p = loaded(f, d.name)
          val crasp = Evaluator(Parser.parse(ToCrasp.show(p.crasp())))
          val ends = values.ends(values.value(e))
          for (w, i) <- words.zipWithIndex do
            val want = (ends(i >> 6) >>> i & 1) != 0
            assertEquals(p.accepts(w), want, s"$e on ${w.mkString}")
            assertEquals(crasp.accepts(w), want, s"C-RASP of $e on ${w.mkString}")
      }
    }

  /** Runs synthesize for Dyck-1 on the words of up to `n` letters. */
  private def synthesize(dir: Path, dialect: String, n: Int, more: String*): (Int, List[String]) =
    val data = dir.resolve("data.csv")
    Files.writeString(data, words.filter(_.length <= n).map(w => s"${if reference.accepts(w) then "+" else "-"},${w.mkString}\n").mkString)
    val log = dir.resolve("log")
    val code = Cli.main(List("rasp", "synthesize", "--dialect", dialect, "--data", data.toString, "--alphabet", "a,b", "--reference", dyck,
      "--out", dir.resolve("out").toString, "--log", log.toString) ++ more)
    (code, Files.readString(log).linesIterator.toList)

  for d <- Synthesis.Dialects do
    test(s"${d.name}: synthesize learns Dyck-1 from few words and counterexamples and proves it") {
      temporary { dir =>
        val (code, log) = synthesize(dir, d.name, 4, "--rounds", "20")
        assertEquals(code, 0)
        assert(log.last.contains("\"verify\": \"PROVED\""), log.last)
        assert(log.init.nonEmpty && log.init.forall(_.contains("\"counterexample\"")), log.mkString("\n"))
        val p = loaded(dir.resolve("out"), d.name)
        for w <- words do assertEquals(p.accepts(w), reference.accepts(w), w.mkString)
      }
    }

  // What the further stages add: a residue other than parity, a factor of four letters, a chain, and "or" of "and"s.
  private val further = List(
    ("length divisible by 3", "Out = %3 = 2", (w: String) => w.length % 3 == 0),
    ("factor abba", "Out = 1 <= F\nF = # E\nE = a & Z\nZ = 1 <= Y\nY = #<(1) X\nX = b & V\nV = 1 <= U\nU = #<(1) T\nT = b & S\nS = 1 <= R\nR = #<(1) a",
      (w: String) => w.contains("abba")))
  for d <- Synthesis.Dialects; (name, rules, member) <- further do
    test(s"${d.name}: the growing search finds what the four stages do not: $name") {
      temporary { dir =>
        val ref = dir.resolve("ref.crasp")
        Files.writeString(ref, s"ALPHABET: a b\n\n${rules.split("\n").reverse.mkString("\n")}\n")
        val r = loaded(ref)
        for w <- words do assertEquals(r.accepts(w), member(w.mkString), w.mkString)
        val data = dir.resolve("data.csv")
        val random = Random(1)
        val longer = List.tabulate(120)(i => List.fill(9 + i % 12)(if random.nextBoolean() then "a" else "b"))
        Files.writeString(data, (words ++ longer).map(w => s"${if member(w.mkString) then "+" else "-"},${w.mkString}\n").mkString)
        def run(learner: String) = Cli.main(List("rasp", "synthesize", "--dialect", d.name, "--data", data.toString, "--alphabet", "a,b",
          "--reference", ref.toString, "--out", dir.resolve("out").toString, "--rounds", "3", "--learner", learner))
        assertEquals(run("growing"), 0)
        val p = loaded(dir.resolve("out"), d.name)
        for w <- words do assertEquals(p.accepts(w), member(w.mkString), w.mkString)
      }
    }

  test("agreement up to a length is not a proof") {
    temporary { dir =>
      val f = dir.resolve("p.srasp")
      // Dyck-1, but for words of more than 9 letters.
      Files.writeString(f, "alphabet a b\na = symbol a\nb = symbol b\nna = psum(a)\nnb = psum(b)\nbad = na < nb\n" +
        "seen = rightmost(bad@j, true)\nlong = pos > 9\nok = na = nb & !bad & !seen\nout = ok | long\noutput out\n")
      val p = loaded(f)
      // A solver that gives no answer.
      def decide(n: Option[Int]) = Learning.decide(p, reference, "kind2", 10, 100, n, kind2 = Some("/usr/bin/true"))
      assertEquals(decide(None), Learning.Verdict.Unknown)
      assertEquals(decide(Some(9)), Learning.Verdict.ProvedUpTo(9))
      assert(decide(Some(10)).isInstanceOf[Learning.Verdict.Refuted])
      val (code, log) = synthesize(dir, "s-rasp", 6, "--route", "kind2", "--kind2", "/usr/bin/true", "--max-length", "8",
        "--unknown-retries", "0")
      assertEquals(code, 3)
      assert(log.last.contains("\"verify\": \"UNKNOWN\"") && log.last.contains("\"no_difference_up_to\": 8"), log.last)
      // Without a length bound, a last round that the solver leaves open is not a refutation either.
      assertEquals(synthesize(dir, "s-rasp", 6, "--route", "kind2", "--kind2", "/usr/bin/true", "--rounds", log.length.toString)._1, 3)
    }
  }
