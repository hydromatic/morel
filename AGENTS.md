<!--
{% comment %}
Licensed to Julian Hyde under one or more contributor license
agreements.  See the NOTICE file distributed with this work
for additional information regarding copyright ownership.
Julian Hyde licenses this file to you under the Apache
License, Version 2.0 (the "License"); you may not use this
file except in compliance with the License.  You may obtain a
copy of the License at

http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
either express or implied.  See the License for the specific
language governing permissions and limitations under the
License.
{% endcomment %}
-->

# Claude Code Notes

This file provides guidance to Claude Code (claude.ai/code) when working
with code in this repository.

## Overview

Morel is a Standard ML interpreter with relational extensions,
implemented in Java. It allows users to write Standard ML code with
SQL-like query expressions to operate on in-memory data structures.
The project uses Apache Calcite for query optimization and planning.

## Build and Test Commands

### Building
```bash
./mvnw install              # Full build with all checks
./mvnw verify               # Compile and run tests
./mvnw compile              # Compile only
```

### Running Tests
```bash
./mvnw test                 # Run all tests
./mvnw test -Dtest=MainTest # Run specific test class
./mvnw test -Dtest=MainTest#testRepl # Run specific test method

# Run individual .smli script test files
./morel src/test/resources/script/wordle.smli

# Run individual script with visible output (for debugging)
# The --echo flag shows test output to stdout in real-time
./morel --echo src/test/resources/script/wordle.smli
```

### Running the Shell
```bash
./morel                     # Start interactive REPL
./morel -e '1 + 2'          # Evaluate expression and exit
```

### Code Quality
```bash
./mvnw checkstyle:check     # Run checkstyle
./mvnw javadoc:javadoc      # Generate javadoc
```

Note: The build uses Google Java Format automatically during the
`process-sources` phase. Checkstyle runs in the same phase.

## Architecture

Morel follows a traditional interpreter pipeline:
Parse → Type Check → Compile → Evaluate.

### Core Components

**Parser (`net.hydromatic.morel.parse`)**
- `MorelParser.jj`: JavaCC grammar for Standard ML plus extensions
- `MorelParserImpl`: Generated parser implementation
- Produces AST (`Ast` nodes)

**AST Layer (`net.hydromatic.morel.ast`)**
- `Ast`: User-facing abstract syntax tree from parser
- `Core`: Internal representation after type resolution
- `AstBuilder`, `CoreBuilder`: Fluent builders for constructing nodes
- `Visitor`, `Shuttle`: Tree traversal patterns

**Type System (`net.hydromatic.morel.type`)**
- `TypeSystem`: Central registry for types
- `Type` hierarchy: `PrimitiveType`, `RecordType`, `TupleType`,
  `ListType`, `FnType`, `DataType`, `TypeVar`, etc.
- `TypeVar`: Polymorphic type variables (parametric polymorphism)
- `TypeUnifier`: Hindley-Milner type inference using unification
- `Binding`: Associates names with types and values

**Compilation (`net.hydromatic.morel.compile`)**
- `TypeResolver`: Type inference and checking; converts `Ast` to `Core`
- `Compiler`: Compiles typed `Core` expressions into executable `Code`
- `Environment`: Symbol table holding bindings
- `BuiltIn`: Defines all built-in functions, operators, and types
- `CalciteCompiler`: Translates relational expressions to Calcite plans
- `Resolver`: Resolves names and converts patterns to code

**Evaluation (`net.hydromatic.morel.eval`)**
- `Code`: Interface for executable code nodes
- `Codes`: Implementations of all code types, and the registry of
  built-in values (`BUILT_IN_VALUES`)
- `BuiltInExn`, `MorelRuntimeException`: Built-in exceptions and the
  Java exception that carries them
- `EvalEnv`: Runtime environment mapping variables to values
- `Closure`: Function values that capture their environment
- `Applicable`: Function objects with apply methods
- `Session`: Maintains REPL state and configuration

**Built-in implementations (`net.hydromatic.morel.eval.code`)**
- One class per group of related structures: `ListCodes` (Bag, List,
  ListPair), `StringCodes` (Char, String), `RealCodes` (Real, Math),
  `DateCodes` (Date, Time), `OptionCodes` (Option, Either),
  `GeneralCodes` (General, Op, Order, Bool, Fn), `SysCodes` (Sys,
  Interact, Datalog, Test, Variant, PP), `IntCodes`, `WordCodes`,
  `DecimalCodes`, `VectorCodes`, `RelationalCodes`, `RangeCodes`
- Each has a `register` method called from `Codes`' static initializer
- `BaseApplicable*`, `BasePositionedApplicable*`: package-private base
  classes for implementations

**Datalog (`net.hydromatic.morel.datalog`)**
- `DatalogParserImpl`: JavaCC parser for Datalog syntax
- `DatalogAst`: Datalog abstract syntax tree nodes
- `DatalogAnalyzer`: Safety and stratification checking
- `DatalogTranslator`: Translates Datalog to Morel source
- `DatalogEvaluator`: Orchestrates parse → analyze → translate → execute

**Foreign Interface (`net.hydromatic.morel.foreign`)**
- `ForeignValue`: Interface for exposing Java values/functions to Morel
- `Calcite`: Integration with Apache Calcite for relational queries
- `DataSet`: Abstraction for queryable datasets (backed by Calcite)

**Main Entry Points**
- `Main`: REPL implementation with shell and sub-shell support
- `Shell`: Handles command execution and error reporting

### Key Execution Flow

1. **Parsing**: User input → `MorelParser` → `Ast` nodes
2. **Type Resolution**: `Ast` + `Environment` → `TypeResolver` →
   typed `Core` nodes
3. **Compilation**: `Core` → `Compiler` → `Code` nodes
4. **Evaluation**: `Code` + `EvalEnv` → execution → result value

### Important Implementation Details

**Type Inference**
- Uses Hindley-Milner algorithm (Algorithm W) via `TypeResolver`
- Type variables represent unknown types during inference
- Unification (`TypeUnifier`) propagates type constraints
- Generalization introduces polymorphism at `let` bindings

**Relational Extensions**
- `from` expressions are first-class and composable
- TypeResolver converts `from` to `Core.From` nodes
- Compiler can either:
  - Inline as nested loops (simple cases)
  - Send to `CalciteCompiler` for optimization (complex queries)
- Integration with Calcite allows joining external data sources

**Overloading**
- Functions like `+`, `max`, `empty` support multiple type signatures
- Declared using `over` (declares overloaded name) and `inst` (adds
  instance)
- Bindings track `overloadId` to distinguish overload instances
- Type resolution selects appropriate instance based on argument types

**Pattern Matching**
- Patterns appear in `val`, `fun`, `case`, `fn`, and `from`
- `PatternCoverageChecker` ensures exhaustiveness and redundancy
- Compiled to decision trees with guards

## Test Organization

Tests are in `src/test/java` and use JUnit 5. The main test
infrastructure:

- `MainTest`: Primary tests using the `Ml` helper class
- `Ml.ml()`: Helper to run Morel code and check results
- `src/test/resources/script/`: Reference test files (`.smli` suffix)
  - These are Morel source files with expected output
  - Run via `MainTest` methods that check actual vs. expected output
  - The format, harness and output matching are described in
    `docs/script-format.md`; a script with a `(*) requires: <condition>`
    header line runs only when the condition holds

Key test files in `src/test/resources/script/`:
- `built-in.smli`: Tests for built-in functions and operators
- `relational.smli`: Tests for relational/query features
- `simple.smli`: Basic language features
- `datatype.smli`: Algebraic data types
- `type.smli`: Type system tests
- `foreign.smli`: Foreign value integration
- `datalog.smli`: Datalog interface tests

## Common Development Patterns

### Adding a Built-in Function

1. Add the function definition in `BuiltIn.java`
2. Register it in the appropriate structure (LIST, STRING, etc.)
3. Add tests in the corresponding `src/test/resources/script/` file
4. Update type signatures if polymorphic

### Adding a Standard Basis Library Structure

When implementing a structure from the
[SML Standard Basis Library](https://smlfamily.github.io/Basis/):

1. **`BuiltIn.java`** — If the structure introduces a new abstract type
   (e.g., `eqtype time`), add it to the `Eqtype` enum (zero type parameters)
   or `Datatype` enum (with type parameters). Then add one enum constant per
   function/value in the structure, named `STRUCTNAME_FUNCTIONNAME` (e.g.,
   `TIME_FROM_REAL`). Mark a constant as a method (`true` flag) if its first
   argument — or the first element of its tuple argument — is the structure's
   own type, following the same pattern as `REAL_COMPARE`.

2. **`eval/code/{Group}Codes.java`** — Add an `Applicable`
   implementation for each function, as a `private static final` field
   in the class for the structure's group (or a new class, which must
   also be called from the static initializer in `Codes`), and add it
   to that class's `register` method. If the structure has an exception
   (e.g., `exception Time`), add it to `BuiltInExn`.

3. **`lib/{name}.sig`** — Add a signature file declaring each `val`,
   `eqtype`/`type`, `datatype`, and `exception` in the structure. Types
   must agree with `BuiltIn.java` — `LintTest#testSignatures` cross-checks
   the two. Wrap reserved-word names (e.g., `take`, `order`, `exists`) and
   operator symbols (e.g., `^`, `<`, `@`) in backticks. Comment out
   unimplemented entries with a block comment so they remain visible.
   A member with several `BuiltIn` constants of the same name, such as
   `Range.contains`, is overloaded: give it one `val` spec per constant,
   first the one that the member's value is (the first in `BuiltIn`).

   **Spec-attribute convention.** Use attributes in `.sig` files to carry
   metadata for generated docs and lint checks.

   On a `val` spec:

   * `(** description text *)` — prose description, immediately above
     the spec. Desugars to `[@@doc "..."]`.
   * `[@@prototype "drop (b, i)"]` — call form with named parameters,
     for use in generated docs.
   * `[@@method]` — function is postfix-callable (its first argument,
     or the first element of its tuple argument, is the structure's
     own type).
   * `[@@specified "morel"]` — distinguishes Morel extensions from
     SML Basis members; defaults to `"basis"` if absent.
   * `[@@syntax "infix"]` — declares operator syntax (`"infix"`,
     `"prefix"`); omit for ordinary functions.
   * `[@@extra "..."]` — supplemental sentence appended after the
     description in generated docs.

   On a `type`, `datatype`, or `exception` spec: the same `(** ... *)`
   doc-comment convention applies; `[@@specified "morel"]` may appear
   where relevant.

   Structure-level metadata follows the `end` of the signature declaration:

   * `[@@description "one-line summary."]` — short description for
     the structure-index table.
   * `(** Longer paragraph(s)... *)` — multi-paragraph
     overview shown at the top of the structure's doc page.
   * `[@@specified "morel"]` — defaults `specified` for every spec
     in the structure to this value.

4. **`src/test/resources/script/built-in.smli`** — Add tests for all
   functions, inserted alphabetically by structure name. Include a test that
   prints the whole structure (e.g., `Time;`) and postfix syntax tests for
   method functions (e.g., `t.toReal ()`). Update any environment count tests
   in `misc.smli` if they exist.

5. **`docs/lib/{name}.md`** (new file) — Create a doc page using the license
   header from an existing page, with `[//]: # (start:lib/{name})` and
   `[//]: # (end:lib/{name})` markers. The content between the markers is
   auto-generated from `lib/{name}.sig`.

6. **Regenerate docs** — Run `./mvnw test -Dtest=LintTest` to validate. The
   test fails with diffs showing what content to insert between the markers in
   the `.md` files. Copy the generated content into `docs/lib/{name}.md`,
   `docs/lib/index.md`, and `docs/reference.md`.

Notes:
- In Morel, `LargeReal.real` = `real` and `LargeInt.int` = `int`.
- Enum constants in `BuiltIn.java`, and fields and `register` entries in
  `eval/code/*Codes.java`, must be in alphabetical order within their
  sort region (checked by `LintTest.testLint`).
- For opaque eqtypes (like `time`) backed by non-List Java objects,
  `Pretty.java` handles printing via `!(value instanceof List)` in
  `prettyDataType`.
- A `.sig` file is signature-driven for lint: as soon as `lib/{name}.sig`
  exists, `LintTest` (`testSignatures`, `testStructureDocs`,
  `testGeneratedSections`) requires the full `BuiltIn`/`eval.code`
  implementation, a `docs/lib/{name}.md` page, and the
  `index.md`/`reference.md` rows. You cannot land the `.sig` on its own;
  add it together with the implementation and docs.
- `LintTest.testSignatures` emits the exact expected `BuiltIn` enum entries
  (rendered from the `.sig`); copy them as a starting point. It matches by
  `(structure, mlName, type)`, not by Java constant name, but the constant
  names must still be alphabetically sorted and follow the `STRUCT_OP_PLUS`
  convention for operator members.
- Regenerate idempotent `.smli` expected output by putting a single `> x`
  placeholder line after each command and running
  `./morel --echo <abs-path>`; the generated `<file>.smli.out` holds the
  authoritative output (a single placeholder expands to a multi-line result).
  Copy it back over the source. Operator/reserved members are invoked with
  backticks, e.g. `` Word.`<<` (a, b) ``.
- A top-level string value that contains at least `rawStrings` (default 2)
  newlines, has no space before a newline, and is otherwise printable
  ASCII is printed as a raw string literal, `{|...|}` (or `{id|...|id}` if the
  content contains `|}`, the tag being lower-case letters and underscores),
  with verbatim content; the `{_|` form, whose tag starts with an underscore
  and whose content starts on the next line (the newline after the fence is
  not content), is used when the second line starts with a space. `Pretty`
  prints these forms, in the shell and in scripts (scripts that print strings
  with one newline set `rawStrings` to 1), and `OutputMatcher` treats them
  as equivalent to the escaped literal.
- Adding a structure adds one top-level binding, so regenerate the
  environment-count tests in `built-in/sys.smli` and `misc.smli`.

#### When the structure introduces a new primitive type with literals

`Word` added a new `PrimitiveType` (`WORD`) with literal syntax (`0w255`,
`0wx1f`). This is beyond the 6-step recipe above; it follows the
"Adding a Language Feature" path and touches:

- `type/PrimitiveType.java` — new enum constant (auto-registered by name via
  `TypeSystem`'s `PrimitiveType.values()` loop). **Literals must be a
  `PrimitiveType`, not an `Eqtype`** — the literal pipeline (Ast to Core to
  Code) only carries `PrimitiveType` values. (The `.sig` still writes
  `eqtype word`, as `int.sig` writes `eqtype int`.)
- `ast/Op.java` — `X_LITERAL` and `X_LITERAL_PAT` ops, plus the `toPat()`
  case.
- `MorelParser.jj` — lexer token(s) and a production wired into `literal()`
  (which feeds both expressions and patterns).
- `ast/Ast.java` **and** `ast/Core.java` — add the new pat op to the
  `LiteralPat` constructor `checkArgument` whitelists (easy to miss; the Core
  one surfaces only at runtime as a swallowed compile error).
- `ast/AstBuilder.java`, `ast/CoreBuilder.java` — `xLiteral` builders and the
  `CoreBuilder.literal(PrimitiveType, ...)` switch case.
- `compile/TypeResolver.java` (expr + pat + `getType`), `compile/Resolver.java`
  (expr + pat), `compile/Compiler.java` (constant lowering).
- `eval/Closure.java` — both literal-pattern matchers (`bindRecurse` and
  `StackClosure.pushBindings`).
- `compile/PatternCoverageChecker.java`, `compile/Generators.java` — the
  literal-pat switches.
- `compile/Pretty.java` — `prettyPrimitive` (sorted; `word` after `unit`).
- `SignatureChecker.java` (test) — add the type name to the `str()` switch so
  it renders as the bare constant (e.g. `WORD`), matching `BuiltIn`.

Note the `LargeInt`-is-fixed-precision gotcha: `LargeInt.int` = the 32-bit
`int`, so `Word.toLargeInt`/`toLargeIntX` raise `Overflow` for values that
don't fit in `int` and cannot honor the spec's "never raises" for `toLargeIntX`.

### The Spark adapter

The Spark backend (`net.hydromatic.morel.spark`) needs JDK 17 and the gRPC,
protobuf and Arrow libraries, so it is compiled only under the `spark` Maven
profile, which activates on JDK 17 and later; on older JDKs the package is
excluded and Morel builds without it. The rest of Morel refers to it only
through `foreign.SparkBackend`, which loads it by name. Protobuf messages and
gRPC stubs are generated from `src/main/protobuf/spark/connect/*.proto`
(vendored from Spark 4.0.0) into `target/generated-sources/protobuf`.

The adapter is absent below JDK 17, so a test that touches it must say so --
`assumeTrue(SparkBackend.isAvailable(), ...)` -- or it will fail on the JDK 8
and 11 configurations of CI, where even the offline (`mock:`) connection
cannot be opened. `fullMake` cannot see that, because it runs on one JDK
with the profile on; this reproduces it on any JDK:

```bash
./mvnw verify -P '!spark'
```

To run the tests that need a Spark Connect server (Docker required):

```bash
export SPARK_REMOTE=$(src/test/resources/spark/spark-server.sh start)
./mvnw test -Dtest=SparkConnectTest -Dmorel.spark=true
```

To use that server from a session, where `--spark` binds it as `spark` and
sends each query to it:

```bash
./morel --spark
```

The plan and design for the Spark work are `plan.md` and `spec.md` on the
[`467-spark`](https://github.com/julianhyde/morel/tree/467-spark) branch,
which are not merged to main: the design and the diary of the work, not
reference material. The reference material is
[docs/spark.md](docs/spark.md).

### Adding a Language Feature

1. Update `MorelParser.jj` grammar
2. Add AST node types to `Ast.java` if needed
3. Update `TypeResolver.java` for type checking
4. Add compilation logic in `Compiler.java`
5. Add evaluation logic in `Codes.java` (`Code` nodes) or
   `eval/code/*Codes.java` (built-in functions)
6. Add tests

### Debugging Type Errors

- The `TypeResolver` tracks type constraints during inference
- Look for `unify()` calls to see where types are constrained
- Type variables have unique IDs; follow them through unification
- The `Tracer` interface can log type resolution steps

### Multi-line string formatting

Morel's linter (`LintTest`) requires that string literals that contain
line endings are split across lines, but if the total string can fit
on one line Google Java Format will join the lines. Add `//` after the
first `\n"` to prevent this. For example:

```java
String s = "first line\n" //
    + "second line";
```

### English

We use American English. Use "optimize" instead of "optimise",
"behavior" instead of "behaviour", etc.

### Verification

Before a commit, run the `fullMake` command (in `/usr/local/bin` and on path).
