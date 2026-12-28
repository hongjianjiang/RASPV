package raspv

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Random
import raspv.brasp.Brasp
import raspv.crasp.{CRASP, Evaluator, Parser}
import raspv.tracr.*

/** The translations into Tracr's RASP, run by the RASP interpreter in Scala and
  * compared with the B-RASP and C-RASP evaluators. Tracr itself is not needed. */
class TracrSuite extends munit.FunSuite:
  private val generate = DraspSuite()

  private def words(alphabet: List[String], maxLength: Int) = generate.words(alphabet, maxLength)

  private def check(p: Program, reference: Vector[String] => Boolean, maxLength: Int, clue: Any): Unit =
    // Tracr's Map reads one operator and its SequenceMap two.
    p.nodes.foreach { case Node.Elementwise(e) => assert(Ex.refs(e).length <= 2); case _ => () }
    p.python
    val wrong = words(p.alphabet, maxLength).filter(w => p.accepts(w) != reference(w)).take(3).map(_.mkString).toList
    assertEquals(wrong, Nil, clue)

  private def check(source: Brasp.Program, maxLength: Int): Unit =
    check(FromBrasp.translate(source), Brasp.accepts(source, _), maxLength, source)
  private def check(source: CRASP, maxLength: Int): Unit =
    val evaluator = Evaluator(source)
    check(FromCrasp.translate(source), evaluator.accepts(_), maxLength, source)

  private val classic = Path.of("..", "benchmarks", "learning", "reference", "classic")
  private def files(extension: String): List[Path] =
    Files.list(classic).iterator.asScala.filter(_.toString.endsWith(extension)).toList.sorted

  test("the Classic references keep their languages") {
    val (brasp, crasp) = (files(".brasp"), files(".crasp"))
    assertEquals((brasp.length, crasp.length), (11, 12))
    brasp.foreach(f => check(Brasp.parse(Files.readString(f)), 7))
    crasp.foreach(f => check(Parser.parseFile(f), 7))
  }

  test("random B-RASP programs keep their languages") {
    val rng = Random(2029)
    for _ <- 0 until 300 do check(generate.randomBrasp(rng, List("a", "b"), 2 + rng.nextInt(5)), 6)
  }

  test("random C-RASP programs keep their languages") {
    val rng = Random(2030)
    for _ <- 0 until 300 do check(generate.randomCrasp(rng, 1 + rng.nextInt(4)), 6)
  }

  test("the Python source of a small program") {
    val p = FromCrasp.translate(Parser.parse("ALPHABET: a b\nOut = #a = #b"))
    assert(p.python.contains(
      """x2 = rasp.SequenceMap(lambda x, y: y if (x == "a") else -1, rasp.tokens, rasp.indices)
        |x3 = rasp.SelectorWidth(rasp.Select(x2, rasp.indices, lambda k, q: (0 <= k) and (k <= q)))""".stripMargin),
      p.python)
    assertEquals(p.widths, 2)
  }

  test("a recursive program has no transformer") {
    intercept[Unsupported](FromCrasp.translate(Parser.parse("ALPHABET: a b\nOut = a | 0 < C\nC = #<(1) Out")))
  }
