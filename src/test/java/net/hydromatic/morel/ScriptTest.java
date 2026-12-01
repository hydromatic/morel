/*
 * Licensed to Julian Hyde under one or more contributor license
 * agreements.  See the NOTICE file distributed with this work
 * for additional information regarding copyright ownership.
 * Julian Hyde licenses this file to you under the Apache
 * License, Version 2.0 (the "License"); you may not use this
 * file except in compliance with the License.  You may obtain a
 * copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 * either express or implied.  See the License for the specific
 * language governing permissions and limitations under the
 * License.
 */
package net.hydromatic.morel;

import static java.util.Objects.requireNonNull;
import static net.hydromatic.morel.TestUtils.first;
import static net.hydromatic.morel.TestUtils.n2u;
import static net.hydromatic.morel.TestUtils.toCamelCase;
import static net.hydromatic.morel.TestUtils.urlToFile;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.google.common.collect.ImmutableMap;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.hydromatic.morel.ast.Core;
import net.hydromatic.morel.compile.BuiltIn;
import net.hydromatic.morel.compile.Tracer;
import net.hydromatic.morel.compile.Tracers;
import net.hydromatic.morel.eval.Code;
import net.hydromatic.morel.eval.Codes;
import net.hydromatic.morel.eval.Prop;
import net.hydromatic.morel.foreign.SparkBackend;
import net.hydromatic.morel.tpcds.TpcdsChecker;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Test that runs files and checks the results. */
public class ScriptTest {
  /** The slowest tests in the system and how many seconds they take to run. */
  private static final Map<String, Integer> TEST_TIMINGS =
      ImmutableMap.<String, Integer>builder()
          .put("script/wordle.smli", 44)
          .put("script/built-in.smli", 5)
          .put("script/blog.smli", 20)
          .put("script/pretty.smli", 14)
          .put("script/such-that.smli", 16)
          .put("script/hybrid.smli", 18)
          .put("script/foreign.smli", 13)
          .put("script/logic.smli", 15)
          .build();

  /**
   * Lock that each script holds, shared, while it runs, and that a TPC-DS
   * script holds alone. A TPC-DS script uses every core and gigabytes of memory
   * for minutes; run beside the other scripts, it slowed the slowest of them,
   * {@code wordle.smli}, past its timeout.
   */
  private static final String SCRIPTS =
      "net.hydromatic.morel.ScriptTest.scripts";

  public ScriptTest() {}

  /** For {@link ParameterizedTest} runner. */
  @SuppressWarnings("unused")
  static Stream<Arguments> data() {
    // Start with a test file we know exists, then find the directory and list
    // its files.
    final String first = "script/simple.smli";
    return data_(first);
  }

  @ParameterizedTest
  @MethodSource("data")
  @Timeout(60)
  @ResourceLock(value = SCRIPTS, mode = ResourceAccessMode.READ)
  void test(String path) throws Exception {
    final Set<String> conditions = checkRequires(path);
    if (conditions.contains("spark")) {
      // The script assumes that "spark" is bound to a live connection, as
      // Spark.connect would return it; bind it, and close it afterwards.
      try (SparkConnectionValue spark = new SparkConnectionValue(sparkUri())) {
        Script.create(path).withValues(ImmutableMap.of("spark", spark)).run();
      }
      return;
    }
    // A TPC-DS script takes longer than this method's timeout; it runs in
    // testScriptTpcds.
    assumeTrue(!conditions.contains("tpcds"), "run by testScriptTpcds");
    Method method = findMethod(path);
    if (method != null) {
      try {
        method.invoke(this);
      } catch (InvocationTargetException e) {
        Throwable cause = e.getCause();
        if (cause instanceof Exception) {
          throw (Exception) cause;
        }
        if (cause instanceof Error) {
          throw (Error) cause;
        }
        throw e;
      }
    } else {
      checkRun(path);
    }
  }

  /**
   * Runs {@code tpcds-10m.smli}, the TPC-DS queries at scale factor 0.01,
   * checking each query's value against Spark SQL's answer.
   */
  @Test
  @Timeout(1800)
  @ResourceLock(SCRIPTS)
  void testScriptTpcds() throws Exception {
    assumeTrue(holds("tpcds"), "requires tpcds");
    checkTpcds("script/tpcds-10m.smli", false);
  }

  /**
   * Runs the TPC-DS script with every query pushed down to Spark, and checks
   * each query's value against Spark SQL's answer.
   *
   * <p>The server must hold the data set, as database {@code tpcds}: start it
   * with {@code spark-server.sh start --tpcds DIR}, where {@code DIR} is the
   * directory that {@code morel.tpcds} names. Before the script, the harness
   * binds {@code tpcds} to the server's database; a query that Spark cannot do
   * fails, rather than being evaluated here. The script's output is the same as
   * when it runs locally.
   */
  @Test
  @Timeout(3600)
  @ResourceLock(SCRIPTS)
  void testScriptTpcdsSpark() throws Exception {
    assumeTrue(holds("tpcds"), "requires tpcds");
    assumeTrue(holds("spark"), "requires spark");
    assumeTrue(holds("spark-prepare"), "requires spark-prepare");
    checkTpcds("script/tpcds-10m.smli", true);
  }

  /**
   * Runs a TPC-DS script over the data in the directory that the system
   * property {@code morel.tpcds} names, and checks the value of each query
   * against Spark SQL's answer in its {@code answers} subdirectory.
   */
  private static void checkTpcds(String path, boolean spark) throws Exception {
    final File dataDirectory = tpcdsDirectory();
    final TpcdsChecker checker =
        new TpcdsChecker(new File(dataDirectory, "answers"));
    final Map<Prop, Object> props = new LinkedHashMap<>();
    Prop.DIRECTORY.set(props, dataDirectory);
    AssertionError scriptError = null;
    try (SparkConnectionValue connection =
        spark ? new SparkConnectionValue(sparkUri()) : null) {
      Script script =
          Script.create(
              path, null, false, props, checker.tracer(Tracers.empty()));
      if (connection == null) {
        // The tables are the data set's files.
        script = script.withPrelude("val tpcds = file;");
      } else {
        // The tables are the server's, in its database "tpcds".
        script =
            script
                .withValues(ImmutableMap.of("spark", connection))
                .withPrelude("val tpcds = spark.catalog.tpcds;")
                .withSparkPushDown();
      }
      script.run();
    } catch (AssertionError e) {
      scriptError = e;
    }
    final String failures = checker.failures();
    if (!failures.isEmpty()) {
      final AssertionError e =
          new AssertionError(
              "Queries differ from Spark's answers:\n" + failures);
      if (scriptError != null) {
        e.addSuppressed(scriptError);
      }
      throw e;
    }
    if (scriptError != null) {
      throw scriptError;
    }
  }

  /** Returns the TPC-DS data directory, or null if there is none. */
  private static @Nullable File tpcdsDirectory0() {
    final String dir = System.getProperty("morel.tpcds");
    if (dir == null) {
      return null;
    }
    final File file =
        new File(dir.replaceFirst("^~", System.getProperty("user.home")));
    return new File(file, "answers").isDirectory() ? file : null;
  }

  private static File tpcdsDirectory() {
    return requireNonNull(tpcdsDirectory0(), "tpcds directory");
  }

  /**
   * Skips the test if the script's header has a directive {@code (*) requires:
   * <condition>} whose condition does not hold. The conditions:
   *
   * <ul>
   *   <li>{@code spark-adapter}: the Spark adapter is on the class path (it
   *       needs JDK 17 or later);
   *   <li>{@code no-spark-adapter}: it is not;
   *   <li>{@code spark}: a live Spark Connect server: system property {@code
   *       morel.spark} is set, and {@code SPARK_REMOTE} names the server. The
   *       harness binds {@code spark} to a connection to it, as {@code
   *       Spark.connect} would return, and closes it after the script;
   *   <li>{@code tpcds}: TPC-DS data: system property {@code morel.tpcds} names
   *       a directory that {@code tpcds/generate.sh} wrote, and that holds
   *       Spark SQL's answers in an {@code answers} subdirectory (written by
   *       {@code spark-server.sh start --tpcds}). Before the script, the
   *       harness binds {@code tpcds} to its tables, and it checks the value of
   *       each query that the script binds as {@code rN} against Spark's
   *       answer;
   *   <li>{@code spark-prepare}: the Spark translator exists, that is, the
   *       {@code Spark} structure has {@code prepare}.
   * </ul>
   */
  private static Set<String> checkRequires(String path) throws IOException {
    final Set<String> conditions = new LinkedHashSet<>();
    final URL url =
        requireNonNull(
            ScriptTest.class
                .getClassLoader()
                .getResource(path.replace(File.separatorChar, '/')),
            path);
    final Pattern pattern = Pattern.compile("^\\(\\*\\) requires: (.*)");
    try (Stream<String> lines =
        Files.lines(requireNonNull(urlToFile(url)).toPath())) {
      lines
          .limit(40)
          .forEach(
              line -> {
                final Matcher m = pattern.matcher(line);
                if (m.find()) {
                  // Several conditions, separated by spaces, must all hold.
                  for (String condition : m.group(1).trim().split("\\s+")) {
                    assumeTrue(
                        holds(condition), path + " requires " + condition);
                    conditions.add(condition);
                  }
                }
              });
    }
    return conditions;
  }

  /**
   * Returns the URI of the Spark server.
   *
   * <p>Nothing is added to it: each table of the container says which of its
   * columns hold nulls, in its own {@code morel.nullable} property, because
   * Spark reports every column of a stored table as nullable whatever the
   * schema said. The scott tables' properties are generated from the data set
   * (ScottInit), so a script reads the same types here as it does from the data
   * set itself.
   */
  private static String sparkUri() {
    return requireNonNull(System.getenv("SPARK_REMOTE"));
  }

  /** Returns whether a {@code requires:} condition holds. */
  private static boolean holds(String condition) {
    switch (condition) {
      case "spark-adapter":
        return SparkBackend.isAvailable();
      case "no-spark-adapter":
        return !SparkBackend.isAvailable();
      case "spark":
        return System.getProperty("morel.spark") != null
            && System.getenv("SPARK_REMOTE") != null;
      case "tpcds":
        return tpcdsDirectory0() != null;
      case "spark-prepare":
        // The translator: true once the Spark structure has "prepare".
        final BuiltIn.Structure spark = BuiltIn.BY_STRUCTURE.get("Spark");
        return spark != null && spark.memberMap.containsKey("prepare");
      default:
        throw new IllegalArgumentException(
            "unknown condition '" + condition + "' in requires directive");
    }
  }

  private @Nullable Method findMethod(String path) {
    // E.g. path "script/simple.sml" gives method "testScriptSimple"
    String methodName =
        toCamelCase(
            "test_"
                + path.replace(File.separatorChar, '_')
                    .replaceAll("\\.sml$", ""));
    Method m;
    try {
      m = getClass().getMethod(methodName);
    } catch (NoSuchMethodException e) {
      m = null;
    }
    return m;
  }

  protected void checkRun(String path) throws Exception {
    Script.create(path).run();
  }

  @SuppressWarnings("SameParameterValue")
  protected static Stream<Arguments> data_(String first) {
    // inUrl = "file:/home/fred/morel/target/test-classes/script/agg.sml"
    final URL inUrl = MainTest.class.getResource("/" + n2u(first));
    assertThat(inUrl, notNullValue());
    final File firstFile = urlToFile(inUrl);
    assertThat(firstFile, notNullValue());
    requireNonNull(firstFile);
    final int commonPrefixLength =
        firstFile.getAbsolutePath().length() - first.length();
    final Path dir = firstFile.getParentFile().toPath();
    final Stream<Path> walk;
    try {
      walk = Files.walk(dir);
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
    // Skip the "surefire" subdirectory; it contains output files written by
    // previous test runs (which have the same .smli suffix).
    final File[] files =
        walk.filter(Files::isRegularFile)
            .filter(p -> p.getFileName().toString().matches(".*\\.(sml|smli)$"))
            .filter(p -> !p.toString().contains(File.separator + "surefire"))
            .map(Path::toFile)
            .toArray(File[]::new);
    return Stream.of(first(files, new File[0]))
        .map(f -> f.getAbsolutePath().substring(commonPrefixLength))
        .sorted(
            Comparator.comparingInt(ScriptTest::slowPriority)
                .thenComparing(Comparator.naturalOrder()))
        .map(Arguments::of);
  }

  /**
   * Returns a large negative integer if {@code testPath} is a slow test, a
   * small negative integer if it is faster, and zero if its running time is
   * negligible. Sorting by these integers puts the slow tests first, which
   * minimizes the time for the whole suite when run in parallel.
   */
  private static int slowPriority(String testPath) {
    return -TEST_TIMINGS.getOrDefault(testPath, 0);
  }

  @Test
  void testScript() throws Exception {
    checkRun("script.sml");
  }

  @Test
  void testTypeInference() throws Exception {
    checkRun("script/type-inference.smli");
  }

  /**
   * Runs {@code dual.smli} a second time, in Calcite ("hybrid") mode, asserting
   * that each query is pushed down to Calcite.
   *
   * <p>The ordinary {@link #test} run (via {@link #checkRun}) already exercises
   * {@code dual.smli} in local mode; both runs check the output against the
   * same golden file, since the results are identical (the script runner
   * tolerates reordered bag elements). This run additionally installs a tracer
   * that fails if a query's plan contains no Calcite node.
   */
  @Test
  void testScriptDual() throws Exception {
    Script.create(
            "script/dual.smli",
            null,
            false,
            ImmutableMap.of(Prop.HYBRID, true),
            requireCalciteTracer())
        .run();
  }

  /**
   * Runs {@code triple.smli} a second time, in Calcite ("hybrid") mode,
   * asserting that each query is pushed down, as {@link #testScriptDual} does
   * for the dual script.
   */
  @Test
  void testScriptTripleCalcite() throws Exception {
    Script.create(
            "script/triple.smli",
            null,
            false,
            ImmutableMap.of(Prop.HYBRID, true),
            requireCalciteTracer())
        .run();
  }

  /**
   * Runs {@code triple.smli} a third time, with every query pushed down to
   * Spark.
   *
   * <p>The same queries, the same expected answers, and a third way of
   * computing them. A query that Spark cannot do, or answers differently, fails
   * here.
   */
  @Test
  void testScriptTripleSpark() throws Exception {
    assumeTrue(holds("spark"), "requires spark");
    assumeTrue(holds("spark-prepare"), "requires spark-prepare");
    try (SparkConnectionValue spark = new SparkConnectionValue(sparkUri())) {
      Script.create("script/triple.smli")
          .withValues(ImmutableMap.of("spark", spark))
          .withSparkPushDown()
          .run();
    }
  }

  /**
   * Returns a tracer that fails if a statement's plan is not (even partly)
   * pushed down to Calcite. Statements that cannot be pushed down -- a call to
   * the {@code Sys} structure such as {@code Sys.set} -- are exempt (the "deny
   * list").
   */
  private static Tracer requireCalciteTracer() {
    // Capture the fully-inlined core (pass -1) of each statement, then check
    // its plan when code is generated.
    final Core.Decl[] lastCore = {null};
    return Tracers.withOnPlan(
        Tracers.withOnCore(Tracers.empty(), -1, d -> lastCore[0] = d),
        code -> assertPushedDown(lastCore[0], code));
  }

  private static void assertPushedDown(Core.@Nullable Decl decl, Code code) {
    if (!(decl instanceof Core.NonRecValDecl)) {
      return; // not an expression statement; nothing to push down
    }
    final Core.Exp exp = ((Core.NonRecValDecl) decl).exp;
    final BuiltIn builtIn = exp.builtIn();
    if (builtIn != null && "Sys".equals(builtIn.structure)) {
      return; // e.g. Sys.set; cannot be pushed down
    }
    // A pushed-down plan contains a "calcite(...)" node (possibly nested inside
    // a "globalMarshal(...)" wrapper).
    final String plan = Codes.describe(code);
    if (!plan.contains("calcite(")) {
      throw new AssertionError(
          "query was not pushed down to Calcite: "
              + exp
              + "\n" //
              + "  plan: "
              + plan);
    }
  }
}

// End ScriptTest.java
