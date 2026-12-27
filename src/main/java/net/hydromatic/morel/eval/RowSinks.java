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
package net.hydromatic.morel.eval;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.Comparators.isInOrder;
import static java.util.Objects.requireNonNull;
import static net.hydromatic.morel.eval.Codes.OPTION_NONE;
import static net.hydromatic.morel.eval.Codes.optionSome;
import static net.hydromatic.morel.util.Ord.forEachIndexed;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Iterables;
import com.google.common.collect.ListMultimap;
import com.google.common.collect.MultimapBuilder;
import com.google.common.collect.Multimaps;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import net.hydromatic.morel.ast.Core;
import net.hydromatic.morel.ast.Op;
import net.hydromatic.morel.type.RecordType;
import net.hydromatic.morel.util.ImmutablePairList;
import org.jspecify.annotations.Nullable;

/** Implementations of {@link RowSink}. */
@SuppressWarnings({"rawtypes", "unchecked"})
public abstract class RowSinks {
  private RowSinks() {}

  /**
   * Creates a {@link Code} that implements a query.
   *
   * <p>The factory is called once per execution, so each execution gets its own
   * row sinks, and therefore its own row-ordinal counters.
   */
  public static Code from(Supplier<RowSink> rowSinkFactory) {
    return new FromCode(rowSinkFactory);
  }

  /** Creates a {@link RowSink} for an {@code except} step. */
  public static RowSink except(
      boolean distinct,
      ImmutableList<Code> codes,
      ImmutableList<String> names,
      boolean atom,
      ImmutablePairList<String, Code> inSlots,
      RowSink rowSink) {
    return distinct
        ? new ExceptDistinctRowSink(codes, names, atom, inSlots, rowSink)
        : new ExceptAllRowSink(codes, names, atom, inSlots, rowSink);
  }

  /** Creates a {@link RowSink} for a {@code group} step. */
  public static RowSink group(
      Code keyCode,
      ImmutableList<Applicable> aggregateCodes,
      ImmutablePairList<String, Code> inSlots,
      int scanDepth,
      ImmutableList<String> keyNames,
      ImmutableList<String> outNames,
      RowSink rowSink) {
    return new GroupRowSink(
        keyCode,
        aggregateCodes,
        inSlots,
        scanDepth,
        keyNames,
        outNames,
        rowSink);
  }

  /** Creates a {@link RowSink} for an {@code intersect} step. */
  public static RowSink intersect(
      boolean distinct,
      ImmutableList<Code> codes,
      ImmutableList<String> names,
      boolean atom,
      ImmutablePairList<String, Code> inSlots,
      RowSink rowSink) {
    return distinct
        ? new IntersectDistinctRowSink(codes, names, atom, inSlots, rowSink)
        : new IntersectAllRowSink(codes, names, atom, inSlots, rowSink);
  }

  /** Creates a {@link RowSink} for an {@code order} step. */
  public static RowSink order(
      Code code,
      Comparator comparator,
      ImmutablePairList<String, Code> inSlots,
      RowSink rowSink) {
    return new OrderRowSink(code, comparator, inSlots, rowSink);
  }

  /**
   * Creates a {@link RowSink} for a scan, inner {@code join}, or {@code left
   * join} step (all evaluated as nested loops).
   */
  public static RowSink scan(
      Op op,
      Core.Pat pat,
      int varCount,
      Code code,
      Code conditionCode,
      int @Nullable [] ordinalSlots,
      RowSink rowSink) {
    return scan(
        op, pat, varCount, true, code, conditionCode, ordinalSlots, rowSink);
  }

  /**
   * Creates a {@link RowSink} for an inner {@code join} or {@code left join}
   * step whose condition has an equality between a key over the input row and a
   * key over the scanned element, evaluated as a hash join.
   *
   * <p>The collection must not read the current row, and the condition must not
   * read the ordinal. {@code leftKeyCode} reads the input row; {@code
   * rightKeyCode} reads only the element's bindings, which are at the top of
   * the stack. The output, and its order, are those of {@link #scan}.
   */
  public static RowSink hashScan(
      Op op,
      Core.Pat pat,
      int varCount,
      Code code,
      Code conditionCode,
      Code leftKeyCode,
      Code rightKeyCode,
      RowSink rowSink) {
    return hashScan(
        op,
        pat,
        varCount,
        code,
        conditionCode,
        leftKeyCode,
        rightKeyCode,
        true,
        ifNone(op),
        Emit.NOTHING,
        rowSink);
  }

  /**
   * As {@link #hashScan(Op, Core.Pat, int, Code, Code, Code, Code, RowSink)},
   * but with the choices of what to pass on that {@link #scan(Op, Core.Pat,
   * int, boolean, Code, Code, int[], boolean, Emit, Emit, RowSink)} has; so it
   * can be a hash semi-join or anti-join.
   */
  public static RowSink hashScan(
      Op op,
      Core.Pat pat,
      int varCount,
      Code code,
      Code conditionCode,
      Code leftKeyCode,
      Code rightKeyCode,
      boolean emitMatches,
      Emit ifNone,
      Emit ifSome,
      RowSink rowSink) {
    return new HashScanRowSink(
        op,
        pat,
        varCount,
        code,
        conditionCode,
        leftKeyCode,
        rightKeyCode,
        emitMatches,
        ifNone,
        ifSome,
        rowSink);
  }

  /**
   * As {@link #scan(Op, Core.Pat, int, Code, Code, int[], RowSink)}, but {@code
   * dependent} says whether the collection reads the current row. One that does
   * not is evaluated once per execution rather than once per row.
   */
  public static RowSink scan(
      Op op,
      Core.Pat pat,
      int varCount,
      boolean dependent,
      Code code,
      Code conditionCode,
      int @Nullable [] ordinalSlots,
      RowSink rowSink) {
    return scan(
        op,
        pat,
        varCount,
        dependent,
        code,
        conditionCode,
        ordinalSlots,
        true,
        ifNone(op),
        Emit.NOTHING,
        rowSink);
  }

  /**
   * As {@link #scan(Op, Core.Pat, int, boolean, Code, Code, int[], RowSink)},
   * but says what to pass on for each input row: each pair that matches, if
   * {@code emitMatches}; and, once the elements are scanned, {@code ifNone} if
   * no element matched and {@code ifSome} if one did.
   *
   * <p>An inner join is {@code (true, NOTHING, NOTHING)}; a {@code left join}
   * {@code (true, PADDED_ROW, NOTHING)}; a semi-join {@code (false, NOTHING,
   * ROW)}; an anti-join {@code (false, ROW, NOTHING)}. A scan that passes on no
   * match stops at the first, because it knows the answer.
   */
  public static RowSink scan(
      Op op,
      Core.Pat pat,
      int varCount,
      boolean dependent,
      Code code,
      Code conditionCode,
      int @Nullable [] ordinalSlots,
      boolean emitMatches,
      Emit ifNone,
      Emit ifSome,
      RowSink rowSink) {
    return new ScanRowSink(
        op,
        pat,
        varCount,
        dependent,
        code,
        conditionCode,
        ordinalSlots,
        emitMatches,
        ifNone,
        ifSome,
        rowSink);
  }

  /** What an inner join or {@code left join} passes on for an unmatched row. */
  private static Emit ifNone(Op op) {
    return op == Op.LEFT_JOIN ? Emit.PADDED_ROW : Emit.NOTHING;
  }

  /**
   * What a scan passes on for an input row, beyond the pairs that match, once
   * it has scanned the elements.
   */
  public enum Emit {
    /** Nothing. */
    NOTHING,
    /** The input row, as it is. */
    ROW,
    /** The input row, with {@code NONE} for each scanned variable. */
    PADDED_ROW
  }

  /**
   * Creates a build-side {@link RowSink} for a {@code right join} or {@code
   * full join} step. Such a join may emit source ('right') rows that match no
   * input ('left') row, so the source is materialized and probed by each input
   * row, and unmatched source rows are emitted at the end.
   */
  public static RowSink buildJoin(
      Op op,
      Core.Pat pat,
      int varCount,
      int leftSlotCount,
      Code code,
      Code conditionCode,
      int @Nullable [] ordinalSlots,
      RowSink rowSink) {
    return new BuildJoinRowSink(
        op,
        pat,
        varCount,
        leftSlotCount,
        code,
        conditionCode,
        ordinalSlots,
        rowSink);
  }

  /** Creates a {@link RowSink} for a {@code skip} step. */
  public static RowSink skip(Code skipCode, RowSink rowSink) {
    return new SkipRowSink(skipCode, rowSink);
  }

  /** Creates a {@link RowSink} for a {@code take} step. */
  public static RowSink take(Code takeCode, RowSink rowSink) {
    return new TakeRowSink(takeCode, rowSink);
  }

  /** Creates a {@link RowSink} for a {@code union} step. */
  public static RowSink union(
      boolean distinct,
      ImmutableList<Code> codes,
      ImmutableList<String> names,
      boolean atom,
      ImmutablePairList<String, Code> inSlots,
      RowSink rowSink) {
    return new UnionRowSink(distinct, codes, names, atom, inSlots, rowSink);
  }

  /** Creates a {@link RowSink} for a {@code where} step. */
  public static RowSink where(Code filterCode, RowSink rowSink) {
    return new WhereRowSink(filterCode, rowSink);
  }

  /**
   * Creates a {@link RowSink} that evaluates {@code codes} against the current
   * row, pops the top {@code popCount} slots, and pushes the values in their
   * place.
   *
   * <p>A relational tree's node hands its element to the node above as one
   * slot, and this is how it folds the slots it pushed while computing that
   * element back into one. The popped slots are restored before returning, so
   * the sink upstream sees them as it left them.
   */
  public static RowSink yield(
      List<Code> codes,
      int popCount,
      int @Nullable [] ordinalSlots,
      RowSink rowSink) {
    return new YieldRowSink(
        ImmutableList.copyOf(codes), popCount, ordinalSlots, rowSink);
  }

  /**
   * Creates a {@link RowSink} to collect the results of a {@code from}
   * expression.
   */
  public static RowSink collect(Code code, int @Nullable [] ordinalSlots) {
    return new CollectRowSink(code, ordinalSlots);
  }

  /** Code that evaluates a query. */
  private static class FromCode implements Code {
    private final Supplier<RowSink> rowSinkFactory;

    FromCode(Supplier<RowSink> rowSinkFactory) {
      this.rowSinkFactory = requireNonNull(rowSinkFactory);
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start("from", d -> d.arg("sink", rowSinkFactory.get()));
    }

    @Override
    public int maxSlots() {
      return rowSinkFactory.get().maxSlots();
    }

    @Override
    public Object eval(Stack stack) {
      final RowSink rowSink = rowSinkFactory.get();
      rowSink.start(stack);
      rowSink.accept(stack);
      return rowSink.result(stack);
    }
  }

  /** Abstract implementation for row sinks that have one successor. */
  private abstract static class BaseRowSink implements RowSink {
    final RowSink rowSink;

    BaseRowSink(RowSink rowSink) {
      this.rowSink = requireNonNull(rowSink);
    }

    @Override
    public void start(Stack stack) {
      rowSink.start(stack);
    }

    @Override
    public void accept(Stack stack) {
      rowSink.accept(stack);
    }

    @Override
    public List<Object> result(Stack stack) {
      return rowSink.result(stack);
    }

    @Override
    public int maxSlots() {
      return rowSink.maxSlots();
    }
  }

  /**
   * Implementation of {@link RowSink} for a {@code join} step: a scan, inner
   * join, {@code left join}, semi-join or anti-join, evaluated as a nested
   * loop. What it passes on for each input row is set by {@link #emitMatches},
   * {@link #ifNone} and {@link #ifSome}.
   */
  private static class ScanRowSink extends BaseRowSink {
    final Op op; // inner (SCAN) or left
    final Core.Pat pat;
    /** Number of stack slots pushed per element. */
    final int varCount;
    /** Whether the newly scanned fields are optional downstream (left join). */
    final boolean optionalRight;

    /**
     * Whether the collection reads the current row. If not, it is evaluated
     * once, in {@link #start}, and every row scans the same elements.
     */
    final boolean dependent;

    final Code code;
    final Code conditionCode;
    /**
     * Counts candidate pairs, for an {@code ordinal} in the condition; null if
     * the condition does not call it.
     */
    final int @Nullable [] ordinalSlots;

    /** Whether to pass on each pair that matches. */
    final boolean emitMatches;

    /** What to pass on for an input row that no element matches. */
    final Emit ifNone;

    /**
     * What to pass on, besides the pairs, for a row that an element matches.
     */
    final Emit ifSome;

    /**
     * The elements, if the collection is independent; set in {@link #start}.
     */
    @Nullable Iterable<Object> elements;

    ScanRowSink(
        Op op,
        Core.Pat pat,
        int varCount,
        boolean dependent,
        Code code,
        Code conditionCode,
        int @Nullable [] ordinalSlots,
        boolean emitMatches,
        Emit ifNone,
        Emit ifSome,
        RowSink rowSink) {
      super(rowSink);
      checkArgument(
          op == Op.SCAN || op == Op.LEFT_JOIN,
          "not a nested-loop join: %s",
          op);
      this.op = op;
      this.pat = pat;
      this.varCount = varCount;
      this.dependent = dependent;
      this.optionalRight = op.optionalizesRight();
      this.code = code;
      this.conditionCode = conditionCode;
      this.ordinalSlots = ordinalSlots;
      this.emitMatches = emitMatches;
      this.ifNone = requireNonNull(ifNone);
      this.ifSome = requireNonNull(ifSome);
    }

    @Override
    public void start(Stack stack) {
      if (ordinalSlots != null) {
        // The count runs across the whole join, not per input row, so it is
        // reset here rather than in accept.
        ordinalSlots[0] = -1;
      }
      if (!dependent) {
        elements = elements(stack);
      }
      super.start(stack);
    }

    /**
     * Evaluates the collection, using the full stack so that outer variables
     * resolve, as a collection that can be iterated more than once.
     */
    @SuppressWarnings("unchecked")
    private Iterable<Object> elements(Stack stack) {
      final Iterable<Object> iterable = (Iterable<Object>) code.eval(stack);
      return iterable instanceof Collection
          ? iterable
          : ImmutableList.copyOf(iterable);
    }

    /**
     * Returns the name of this scan in a plan: "join", or "semiJoin" or
     * "antiJoin" if it passes on rows rather than pairs; with a prefix, such as
     * "hash", as "hashJoin".
     */
    String name(String prefix) {
      final String name =
          emitMatches ? "join" : ifSome == Emit.ROW ? "semiJoin" : "antiJoin";
      return prefix.isEmpty()
          ? name
          : prefix + Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start(
          name(""),
          d ->
              d.arg("pat", pat.describe(describer))
                  .arg("exp", code)
                  .argIf(
                      "condition",
                      conditionCode,
                      !isConstantTrue(conditionCode))
                  .arg("sink", rowSink));
    }

    static boolean isConstantTrue(Code code) {
      return code.isConstant()
          && Objects.equals(
              code.eval(Stack.withCapacity(code.maxSlots())), true);
    }

    @Override
    public int maxSlots() {
      return Math.max(
          code.maxSlots(),
          varCount + Slots.maxOf(rowSink.maxSlots(), conditionCode));
    }

    @Override
    public void accept(Stack stack) {
      scan(stack, dependent ? elements(stack) : requireNonNull(this.elements));
    }

    /**
     * Joins the input row with each of {@code elements} that matches the
     * condition, and passes each pair on; for a {@code left join}, passes the
     * input row on with {@code NONE}s if none matches.
     */
    void scan(Stack stack, Iterable<Object> elements) {
      // Grow slots if needed for scan variable slots.
      Stack s = stack.ensureSize(varCount);
      final int savedTop = s.save();
      boolean matched = false;
      for (Object element : elements) {
        s.restore(savedTop);
        // Push scan variable bindings onto the stack.
        if (Closure.StackClosure.pushBindings(pat, element, s)) {
          if ((Boolean) conditionCode.eval(s)) {
            matched = true;
            if (!emitMatches) {
              // A semi- or anti-join: one match decides.
              break;
            }
            if (optionalRight) {
              // 'left join': the newly scanned fields are optional downstream,
              // so wrap them in 'SOME'. (The 'on' condition above saw the raw,
              // unwrapped values.)
              for (int k = savedTop; k < savedTop + varCount; k++) {
                s.slots[k] = optionSome(s.slots[k]);
              }
            }
            rowSink.accept(s);
          }
        }
      }
      s.restore(savedTop);
      switch (matched ? ifSome : ifNone) {
        case ROW:
          // A semi-join's row that matched, or an anti-join's that did not.
          rowSink.accept(s);
          break;
        case PADDED_ROW:
          // 'left join' with no matching right row: emit the input ('left')
          // row with 'NONE' for the newly scanned fields.
          for (int k = 0; k < varCount; k++) {
            s.push(OPTION_NONE);
          }
          rowSink.accept(s);
          s.restore(savedTop);
          break;
        default:
          break;
      }
    }
  }

  /**
   * Implementation of {@link RowSink} for an inner {@code join}, {@code left
   * join}, semi-join or anti-join step that is evaluated as a hash join.
   *
   * <p>The collection is evaluated once, in {@link #start}, and each element is
   * put in a bucket by its key. Each input row evaluates its key, and is
   * joined, as {@link ScanRowSink} would join it, with only the elements in
   * that bucket. A bucket holds its elements in the collection's order, so the
   * output is the same as a nested loop's, in the same order. The whole
   * condition is evaluated for each element in the bucket, so conjuncts other
   * than the equality are checked.
   */
  private static class HashScanRowSink extends ScanRowSink {
    final Code leftKeyCode;
    final Code rightKeyCode;

    /** The elements, by key; set in {@link #start}. */
    final Map<Object, List<Object>> buckets = new HashMap<>();

    HashScanRowSink(
        Op op,
        Core.Pat pat,
        int varCount,
        Code code,
        Code conditionCode,
        Code leftKeyCode,
        Code rightKeyCode,
        boolean emitMatches,
        Emit ifNone,
        Emit ifSome,
        RowSink rowSink) {
      super(
          op,
          pat,
          varCount,
          false,
          code,
          conditionCode,
          null,
          emitMatches,
          ifNone,
          ifSome,
          rowSink);
      this.leftKeyCode = requireNonNull(leftKeyCode);
      this.rightKeyCode = requireNonNull(rightKeyCode);
    }

    @Override
    public void start(Stack stack) {
      super.start(stack);
      buckets.clear();
      final Stack s = stack.ensureSize(varCount);
      final int savedTop = s.save();
      for (Object element : requireNonNull(elements)) {
        s.restore(savedTop);
        // An element that does not match the pattern matches no row.
        if (Closure.StackClosure.pushBindings(pat, element, s)) {
          final Object key = rightKeyCode.eval(s);
          buckets.computeIfAbsent(key, k -> new ArrayList<>()).add(element);
        }
      }
      s.restore(savedTop);
      // The buckets hold every element that the scan will read.
      elements = null;
    }

    @Override
    public int maxSlots() {
      return Math.max(
          Math.max(super.maxSlots(), leftKeyCode.maxSlots()),
          varCount + rightKeyCode.maxSlots());
    }

    @Override
    public void accept(Stack stack) {
      final Object key = leftKeyCode.eval(stack);
      final List<Object> bucket = buckets.get(key);
      scan(stack, bucket == null ? ImmutableList.of() : bucket);
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start(
          name("hash"),
          d ->
              d.arg("pat", pat.describe(describer))
                  .arg("exp", code)
                  .arg("leftKey", leftKeyCode)
                  .arg("rightKey", rightKeyCode)
                  .argIf(
                      "condition",
                      conditionCode,
                      !isConstantTrue(conditionCode))
                  .arg("sink", rowSink));
    }
  }

  /**
   * Implementation of {@link RowSink} for a {@code right join} or {@code full
   * join} step.
   *
   * <p>The source ('right') side is materialized once (it is independent of the
   * input). Each input ('left') row probes it; matching pairs are emitted with
   * the input fields wrapped in {@code SOME}. At the end, source rows that
   * matched no input row are emitted with the input fields set to {@code NONE}.
   * For a {@code full join}, an input row that matched nothing is also emitted,
   * with the source fields set to {@code NONE}.
   */
  private static class BuildJoinRowSink extends BaseRowSink {
    final Op op;
    final Core.Pat pat;
    /** Number of stack slots pushed per source element. */
    final int varCount;
    /** Number of stack slots occupied by input ('left') fields. */
    final int leftSlotCount;

    final Code code;
    final Code conditionCode;
    /**
     * Counts candidate pairs, for an {@code ordinal} in the condition; null if
     * the condition does not call it.
     */
    final int @Nullable [] ordinalSlots;

    /** Whether the source fields are optional downstream (full join). */
    final boolean optionalRight;

    final boolean fullJoin;

    /** Materialized source rows; set in {@link #start}. */
    final List<Object> rightRows = new ArrayList<>();
    /**
     * Source rows that have not yet matched any input row (a set bit means the
     * row at that index is unmatched). Iterated by {@link #result} to emit the
     * unmatched rows, visiting only the set bits.
     */
    final BitSet rightUnmatched = new BitSet();

    BuildJoinRowSink(
        Op op,
        Core.Pat pat,
        int varCount,
        int leftSlotCount,
        Code code,
        Code conditionCode,
        int @Nullable [] ordinalSlots,
        RowSink rowSink) {
      super(rowSink);
      checkArgument(
          op == Op.RIGHT_JOIN || op == Op.FULL_JOIN,
          "not a build join: %s",
          op);
      this.op = op;
      this.pat = pat;
      this.varCount = varCount;
      this.leftSlotCount = leftSlotCount;
      this.code = code;
      this.conditionCode = conditionCode;
      this.optionalRight = op.optionalizesRight();
      this.fullJoin = op == Op.FULL_JOIN;
      this.ordinalSlots = ordinalSlots;
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start(
          "buildJoin",
          d ->
              d.arg("pat", pat.describe(describer))
                  .arg("exp", code)
                  .argIf(
                      "condition",
                      conditionCode,
                      !ScanRowSink.isConstantTrue(conditionCode))
                  .arg("sink", rowSink));
    }

    @Override
    public int maxSlots() {
      return Math.max(
          code.maxSlots(),
          leftSlotCount
              + varCount
              + Slots.maxOf(rowSink.maxSlots(), conditionCode));
    }

    @Override
    public void start(Stack stack) {
      if (ordinalSlots != null) {
        // The count runs across the whole join, not per input row.
        ordinalSlots[0] = -1;
      }
      // Materialize the source ('right') side. It is independent of the input,
      // so a single evaluation suffices.
      final Iterable<Object> elements = (Iterable<Object>) code.eval(stack);
      this.rightRows.clear();
      Iterables.addAll(rightRows, elements);
      // Initially every source row is unmatched.
      rightUnmatched.set(0, rightRows.size());
      rightUnmatched.clear(rightRows.size(), rightUnmatched.length());
      super.start(stack);
    }

    @Override
    public void accept(Stack stack) {
      final Stack s = stack.ensureSize(varCount);
      final int savedTop = s.save();
      // Save the raw input ('left') field values. They are present in this row,
      // so we wrap them in 'SOME' below, but must restore them afterward so we
      // do not corrupt the slots seen by earlier steps' loops.
      final Object[] rawLeft = new Object[leftSlotCount];
      System.arraycopy(
          s.slots, savedTop - leftSlotCount, rawLeft, 0, leftSlotCount);
      // Find the source rows matching this input row. The 'on' condition sees
      // the raw, unwrapped values.
      final int[] matchIndexes = new int[rightRows.size()];
      int matchCount = 0;
      for (int ri = 0; ri < rightRows.size(); ri++) {
        s.restore(savedTop);
        if (Closure.StackClosure.pushBindings(pat, rightRows.get(ri), s)
            && (Boolean) conditionCode.eval(s)) {
          matchIndexes[matchCount++] = ri;
          rightUnmatched.clear(ri);
        }
      }
      s.restore(savedTop);
      // The input fields are present, so wrap them in 'SOME'.
      for (int k = savedTop - leftSlotCount; k < savedTop; k++) {
        s.slots[k] = optionSome(s.slots[k]);
      }
      // Emit each matching (input, source) pair.
      for (int m = 0; m < matchCount; m++) {
        s.restore(savedTop);
        Closure.StackClosure.pushBindings(
            pat, rightRows.get(matchIndexes[m]), s);
        if (optionalRight) {
          for (int k = savedTop; k < savedTop + varCount; k++) {
            s.slots[k] = optionSome(s.slots[k]);
          }
        }
        rowSink.accept(s);
      }
      s.restore(savedTop);
      // 'full join': an input row matching no source row is emitted with 'NONE'
      // for the source fields.
      if (fullJoin && matchCount == 0) {
        for (int k = 0; k < varCount; k++) {
          s.push(OPTION_NONE);
        }
        rowSink.accept(s);
        s.restore(savedTop);
      }
      // Restore the raw input field values.
      System.arraycopy(
          rawLeft, 0, s.slots, savedTop - leftSlotCount, leftSlotCount);
    }

    @Override
    public List<Object> result(Stack stack) {
      final Stack s = stack.ensureSize(leftSlotCount + varCount);
      // At this point the input fields are no longer on the stack, so the top
      // is at the query's base.
      final int savedTop = s.save();
      // Emit the source rows that matched no input row, visiting only the set
      // (unmatched) bits.
      for (int ri = rightUnmatched.nextSetBit(0);
          ri >= 0;
          ri = rightUnmatched.nextSetBit(ri + 1)) {
        s.restore(savedTop);
        // The input fields are absent: 'NONE'.
        for (int k = 0; k < leftSlotCount; k++) {
          s.push(OPTION_NONE);
        }
        // The source fields are present.
        if (Closure.StackClosure.pushBindings(pat, rightRows.get(ri), s)) {
          if (optionalRight) {
            for (int k = savedTop + leftSlotCount;
                k < savedTop + leftSlotCount + varCount;
                k++) {
              s.slots[k] = optionSome(s.slots[k]);
            }
          }
          rowSink.accept(s);
        }
      }
      s.restore(savedTop);
      return rowSink.result(stack);
    }
  }

  /** Implementation of {@link RowSink} for a {@code where} step. */
  private static class WhereRowSink extends BaseRowSink {
    final Code filterCode;

    WhereRowSink(Code filterCode, RowSink rowSink) {
      super(rowSink);
      this.filterCode = filterCode;
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start(
          "where", d -> d.arg("condition", filterCode).arg("sink", rowSink));
    }

    @Override
    public int maxSlots() {
      return Slots.maxOf(rowSink.maxSlots(), filterCode);
    }

    @Override
    public void accept(Stack stack) {
      if ((Boolean) filterCode.eval(stack)) {
        rowSink.accept(stack);
      }
    }
  }

  /** Implementation of {@link RowSink} for a {@code skip} step. */
  private static class SkipRowSink extends BaseRowSink {
    final Code skipCode;
    int skip;

    SkipRowSink(Code skipCode, RowSink rowSink) {
      super(rowSink);
      this.skipCode = skipCode;
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start(
          "skip", d -> d.arg("count", skipCode).arg("sink", rowSink));
    }

    @Override
    public int maxSlots() {
      return Slots.maxOf(rowSink.maxSlots(), skipCode);
    }

    @Override
    public void start(Stack stack) {
      skip = (Integer) skipCode.eval(stack);
      rowSink.start(stack);
    }

    @Override
    public void accept(Stack stack) {
      if (skip > 0) {
        --skip;
      } else {
        rowSink.accept(stack);
      }
    }
  }

  /** Implementation of {@link RowSink} for a {@code take} step. */
  private static class TakeRowSink extends BaseRowSink {
    final Code takeCode;
    int take;

    TakeRowSink(Code takeCode, RowSink rowSink) {
      super(rowSink);
      this.takeCode = takeCode;
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start(
          "take", d -> d.arg("count", takeCode).arg("sink", rowSink));
    }

    @Override
    public int maxSlots() {
      return Slots.maxOf(rowSink.maxSlots(), takeCode);
    }

    @Override
    public void start(Stack stack) {
      take = (Integer) takeCode.eval(stack);
      rowSink.start(stack);
    }

    @Override
    public void accept(Stack stack) {
      if (take > 0) {
        --take;
        rowSink.accept(stack);
      }
    }
  }

  /**
   * Implementation of {@link RowSink} for an {@code except}, {@code intersect},
   * or {@code union} step.
   */
  private abstract static class SetRowSink extends BaseRowSink {
    static final int[] ZERO = {};

    final Op op;
    final boolean distinct;
    final ImmutableList<Code> codes;
    final ImmutableList<String> names;
    /**
     * Whether the row is an atom, that is, a single value rather than a record.
     * An atom row has one name, but a row with one name is not necessarily an
     * atom: a record with one field also has one name, and its runtime value is
     * a one-element {@link List}.
     */
    final boolean atom;

    /**
     * (Name, code) slots to capture scope variables during {@code
     * accept(Stack)}.
     */
    final ImmutablePairList<String, Code> inSlots;

    final Map<Object, int[]> map;

    final Object[] values;

    SetRowSink(
        Op op,
        boolean distinct,
        ImmutableList<Code> codes,
        ImmutableList<String> names,
        boolean atom,
        ImmutablePairList<String, Code> inSlots,
        RowSink rowSink) {
      super(rowSink);
      checkArgument(
          op == Op.EXCEPT || op == Op.INTERSECT || op == Op.UNION,
          "invalid op %s",
          op);
      checkArgument(
          isInOrder(names, RecordType.ORDERING),
          "names not in record order: %s",
          names);
      checkArgument(!atom || names.size() == 1, "atom row must have one name");
      this.op = op;
      this.distinct = distinct;
      this.codes = requireNonNull(codes);
      this.names = requireNonNull(names);
      this.atom = atom;
      this.inSlots = requireNonNull(inSlots);
      this.values = new Object[names.size()];
      if (op == Op.UNION && !distinct) {
        // Union-all does not require storage.
        map = ImmutableMap.of();
      } else if (op == Op.INTERSECT && distinct) {
        // Intersect-distinct needs to preserve order of insertion.
        map = new LinkedHashMap<>();
      } else {
        // Except and intersect-all use the map only for probing, so a HashMap
        // is fine.
        map = new HashMap<>();
      }
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start(
          requireNonNull(op.opName),
          d -> {
            d.arg("distinct", distinct);
            forEachIndexed(codes, (code, i) -> d.arg("arg" + i, code));
            d.arg("sink", rowSink);
          });
    }

    /**
     * Returns the map key for {@code element}.
     *
     * <p>For an atom row, the key is the element itself. Otherwise the element
     * is a record, represented at runtime as a {@link List} (see {@link
     * Codes.TupleCode}) with its fields in {@link RecordType#ORDERING} order.
     * Because {@code names} is in that same order, the value's fields are the
     * key directly, matching the key built by {@link #computeKey(Stack)} for
     * the left-hand side, so the two sides probe the same map entries. A
     * one-field record is unwrapped, because {@code computeKey} makes the field
     * value, not a one-element list, the key of a single-name row.
     */
    Object elementKey(Object element) {
      if (atom) {
        return element;
      }
      final List<Object> list = (List<Object>) element;
      if (names.size() == 1) {
        return list.get(0);
      }
      return ImmutableList.copyOf(list);
    }

    /**
     * Adds {@code element} to the collection, and returns whether it was added.
     */
    boolean addElement(Object element) {
      return map.put(elementKey(element), ZERO) == null;
    }

    /** Removes {@code element} from the collection. */
    void removeElement(Object element) {
      map.remove(elementKey(element));
    }

    /** Increments the count of {@code element} in the collection. */
    void incElement(Object element) {
      map.compute(
          elementKey(element),
          (k, v) -> {
            if (v == null) {
              return new int[] {1};
            }
            ++v[0];
            return v;
          });
    }

    /** Does something to the count of {@code element} in the collection. */
    void computeElement(Object element, BiFunction<Object, int[], int[]> fn) {
      map.compute(elementKey(element), fn);
    }

    /** Does something to the count of {@code element} in the collection. */
    void computeIfPresentElement(
        Object element, BiFunction<Object, int[], int[]> fn) {
      map.computeIfPresent(elementKey(element), fn);
    }

    /** Computes the key for the current row using codes for {@code names}. */
    Object computeKey(Stack stack) {
      if (names.size() == 1) {
        int idx = inSlots.leftList().indexOf(names.get(0));
        return inSlots.right(idx).eval(stack);
      } else {
        final Object[] keyValues = new Object[names.size()];
        for (int i = 0; i < names.size(); i++) {
          int idx = inSlots.leftList().indexOf(names.get(i));
          keyValues[i] = inSlots.right(idx).eval(stack);
        }
        return ImmutableList.copyOf(keyValues);
      }
    }

    // Stack-based helpers use inSlots to read scope variables from stack.
    boolean add(Stack stack) {
      return map.put(computeKey(stack), ZERO) == null;
    }

    void remove(Stack stack) {
      map.remove(computeKey(stack));
    }

    void inc(Stack stack) {
      compute(
          stack,
          (k, v) -> {
            if (v == null) {
              return new int[] {1};
            }
            ++v[0];
            return v;
          });
    }

    void dec(Stack stack) {
      computeIfPresent(
          stack,
          (k, v) -> {
            --v[0];
            return v;
          });
    }

    void compute(Stack stack, BiFunction<Object, int[], int[]> fn) {
      map.compute(computeKey(stack), fn);
    }

    void computeIfPresent(Stack stack, BiFunction<Object, int[], int[]> fn) {
      map.computeIfPresent(computeKey(stack), fn);
    }

    void computeIfAbsent(Stack stack, Function<Object, int[]> fn) {
      map.computeIfAbsent(computeKey(stack), fn);
    }

    @Override
    public int maxSlots() {
      return Slots.maxOf(names.size() + rowSink.maxSlots(), codes);
    }

    /**
     * Prepares the stack for a downstream {@code accept()} or {@code result()}
     * call by pushing all key values back onto the stack as stack slots.
     *
     * <p>All scope vars (both formerly stack-based and formerly env-based) are
     * now pushed as stack slots; no {@code globalEnv} extension is needed.
     *
     * <p>The {@code key} is the value stored in the map: a single value when
     * {@code names.size() == 1}, or an {@code ImmutableList} otherwise.
     */
    Stack withRowFromKey(Stack s, Object key) {
      if (names.size() == 1) {
        s.push(key);
      } else {
        @SuppressWarnings("unchecked")
        final List<Object> keyList = (List<Object>) key;
        for (int i = 0; i < names.size(); i++) {
          s.push(keyList.get(i));
        }
      }
      return s;
    }
  }

  /** Implementation of {@link RowSink} for non-distinct {@code except} step. */
  private static class ExceptAllRowSink extends SetRowSink {
    private boolean initialized = false;

    ExceptAllRowSink(
        ImmutableList<Code> codes,
        ImmutableList<String> names,
        boolean atom,
        ImmutablePairList<String, Code> inSlots,
        RowSink rowSink) {
      super(Op.EXCEPT, false, codes, names, atom, inSlots, rowSink);
    }

    @Override
    public void accept(Stack stack) {
      if (!initialized) {
        initialized = true;
        for (Code code : codes) {
          final Iterable<Object> elements = (Iterable<Object>) code.eval(stack);
          for (Object element : elements) {
            incElement(element);
          }
        }
      }
      // Use inSlots to compute the key for the current row from stack.
      final Object value = computeKey(stack);
      int[] count = map.get(value);
      if (count != null && count[0] > 0) {
        --count[0];
        if (count[0] == 0) {
          map.remove(value);
        }
      } else {
        // The row is on the stack, in the one slot the compiler materialized
        // it into; pass the stack through directly.
        rowSink.accept(stack);
      }
    }
  }

  /** Implementation of {@link RowSink} for a distinct {@code except} step. */
  private static class ExceptDistinctRowSink extends SetRowSink {
    ExceptDistinctRowSink(
        ImmutableList<Code> codes,
        ImmutableList<String> names,
        boolean atom,
        ImmutablePairList<String, Code> inSlots,
        RowSink rowSink) {
      super(Op.EXCEPT, true, codes, names, atom, inSlots, rowSink);
    }

    @Override
    public void accept(Stack stack) {
      add(stack);
    }

    @Override
    public List<Object> result(Stack stack) {
      for (Code code : codes) {
        final Iterable<Object> elements = (Iterable<Object>) code.eval(stack);
        for (Object element : elements) {
          removeElement(element);
        }
      }
      if (!map.isEmpty()) {
        Stack s = stack.ensureSize(names.size());
        final int savedTop = s.top;
        for (Object element : map.keySet()) {
          rowSink.accept(withRowFromKey(s, element));
          s.restore(savedTop);
        }
      }
      return rowSink.result(stack);
    }
  }

  /**
   * Implementation of {@link RowSink} for a non-distinct {@code intersect}
   * step.
   *
   * <p>The algorithm is as follows:
   *
   * <ol>
   *   <li>During accept() calls, populate slot 0 with counts from input 0
   *       (upstream).
   *   <li>On first call to accept(), also populate slots 1..n from
   *       codes[0..n-1] (inputs 1..n), then compute min(count0, ..., countN)
   *       and move it into slot 0, removing any keys with min count of 0.
   *   <li>For each accept() call, probe the map for the current element,
   *       decrement its count in slot 0, emit it, and remove it if count
   *       reaches 0. This ensures that elements are emitted in the order they
   *       appear in input 0, with the correct multiplicity.
   * </ol>
   */
  private static class IntersectAllRowSink extends SetRowSink {
    private boolean initialized = false;

    IntersectAllRowSink(
        ImmutableList<Code> codes,
        ImmutableList<String> names,
        boolean atom,
        ImmutablePairList<String, Code> inSlots,
        RowSink rowSink) {
      super(Op.INTERSECT, false, codes, names, atom, inSlots, rowSink);
    }

    @Override
    public void accept(Stack stack) {
      if (!initialized) {
        initialized = true;
        final int n = codes.size();
        for (int i = 0; i < codes.size(); i++) {
          final int slot = i;
          final Code code = codes.get(i);
          final Iterable<Object> elements = (Iterable<Object>) code.eval(stack);
          for (Object element : elements) {
            computeElement(
                element,
                (k, v) -> {
                  if (v == null) {
                    v = new int[n];
                  }
                  ++v[slot];
                  return v;
                });
          }
        }
        map.entrySet()
            .removeIf(
                e -> {
                  int[] counts = e.getValue();
                  int minCount = counts[0];
                  for (int i = 1; i < n; i++) {
                    minCount = Math.min(minCount, counts[i]);
                  }
                  counts[0] = minCount;
                  return minCount == 0;
                });
      }
      // Use inSlots to compute the key for the current row from stack.
      final Object value = computeKey(stack);
      map.computeIfPresent(
          value,
          (k, counts) -> {
            rowSink.accept(stack);
            return --counts[0] == 0 ? null : counts;
          });
    }
  }

  /**
   * Implementation of {@link RowSink} for a distinct {@code intersect} step.
   *
   * <p>The algorithm is as follows:
   *
   * <ol>
   *   <li>Populate the map with (k, 0) for each key k from input 0;
   *   <li>Read input 1, and for each key increments the count.
   *   <li>If there is another input, first remove each key with count zero, and
   *       sets other keys' count to zero. Then repeat from step 1.
   *   <li>Output all keys that have count greater than 0 from the last pass.
   * </ol>
   */
  private static class IntersectDistinctRowSink extends SetRowSink {
    IntersectDistinctRowSink(
        ImmutableList<Code> codes,
        ImmutableList<String> names,
        boolean atom,
        ImmutablePairList<String, Code> inSlots,
        RowSink rowSink) {
      super(Op.INTERSECT, true, codes, names, atom, inSlots, rowSink);
    }

    @Override
    public void accept(Stack stack) {
      // Use inSlots to compute the key for the current row from stack.
      map.computeIfAbsent(computeKey(stack), k -> new int[] {0});
    }

    @Override
    public List<Object> result(Stack stack) {
      int pass = 0;
      for (Code code : codes) {
        final Iterable<Object> elements = (Iterable<Object>) code.eval(stack);
        if (pass++ > 0) {
          map.entrySet().removeIf(e -> e.getValue()[0] == 0);
          map.forEach((k, v) -> v[0] = 0);
        }
        for (Object element : elements) {
          computeIfPresentElement(
              element,
              (k, v) -> {
                ++v[0];
                return v;
              });
        }
      }
      if (!map.isEmpty()) {
        Stack s = stack.ensureSize(names.size());
        final int savedTop = s.top;
        map.forEach(
            (k, v) -> {
              if (v[0] > 0) {
                rowSink.accept(withRowFromKey(s, k));
                s.restore(savedTop);
              }
            });
      }
      return rowSink.result(stack);
    }
  }

  /** Implementation of {@link RowSink} for a {@code union} step. */
  private static class UnionRowSink extends SetRowSink {
    UnionRowSink(
        boolean distinct,
        ImmutableList<Code> codes,
        ImmutableList<String> names,
        boolean atom,
        ImmutablePairList<String, Code> inSlots,
        RowSink rowSink) {
      super(Op.UNION, distinct, codes, names, atom, inSlots, rowSink);
    }

    @Override
    public void accept(Stack stack) {
      if (!distinct || add(stack)) {
        // The row is live on the stack (see ExceptAllRowSink.accept); pass
        // through directly.
        rowSink.accept(stack);
      }
    }

    @Override
    public List<Object> result(Stack stack) {
      Stack s = stack.ensureSize(names.size());
      final int savedTop = s.top;
      for (Code code : codes) {
        final Iterable<Object> elements = (Iterable<Object>) code.eval(stack);
        for (Object element : elements) {
          // Convert the element to key form, which is what withRowFromKey
          // expects; for a one-field record they differ.
          final Object key = elementKey(element);
          if (!distinct || map.put(key, ZERO) == null) {
            rowSink.accept(withRowFromKey(s, key));
            s.restore(savedTop);
          }
        }
      }
      return rowSink.result(stack);
    }
  }

  /** Implementation of {@link RowSink} for a {@code group} step. */
  private static class GroupRowSink extends BaseRowSink {
    final Code keyCode;
    final ImmutableList<String> keyNames;
    /** group names followed by aggregate names */
    final ImmutableList<String> outNames;
    /**
     * (Name, code) slots to capture scope variables during {@code
     * accept(Stack)}.
     */
    final ImmutablePairList<String, Code> inSlots;
    /**
     * Number of {@code inSlots} entries that are stack-layout-based. These are
     * pushed back onto the stack inside {@link Codes#aggregate} at result()
     * time so that {@code argumentCode} can read them via StackCode.
     */
    final int scanDepth;

    final ImmutableList<Applicable> aggregateCodes;
    // Keys iterate in the order they first arrive (not hash order), so that
    // 'group' and 'distinct' preserve the input's arrival order.
    final ListMultimap<Object, Object> map =
        MultimapBuilder.linkedHashKeys().arrayListValues().build();
    final Object @Nullable [] values;

    GroupRowSink(
        Code keyCode,
        ImmutableList<Applicable> aggregateCodes,
        ImmutablePairList<String, Code> inSlots,
        int scanDepth,
        ImmutableList<String> keyNames,
        ImmutableList<String> outNames,
        RowSink rowSink) {
      super(rowSink);
      this.keyCode = requireNonNull(keyCode);
      this.aggregateCodes = requireNonNull(aggregateCodes);
      this.inSlots = requireNonNull(inSlots);
      this.scanDepth = scanDepth;
      this.keyNames = requireNonNull(keyNames);
      this.outNames = requireNonNull(outNames);
      this.values = inSlots.size() == 1 ? null : new Object[inSlots.size()];
      checkArgument(isPrefix(keyNames, outNames));
    }

    @Override
    public int maxSlots() {
      return scanDepth
          + Slots.maxOf(
              Slots.maxOf(rowSink.maxSlots(), keyCode), inSlots.rightList());
    }

    static <E> boolean isPrefix(List<E> list0, List<E> list1) {
      return list0.size() <= list1.size()
          && list0.equals(list1.subList(0, list0.size()));
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start(
          "group",
          d -> {
            d.arg("key", keyCode);
            aggregateCodes.forEach(a -> d.arg("agg", a));
            d.arg("sink", rowSink);
          });
    }

    @Override
    public void accept(Stack stack) {
      if (values == null) {
        map.put(keyCode.eval(stack), inSlots.right(0).eval(stack));
      } else {
        for (int i = 0; i < inSlots.size(); i++) {
          values[i] = inSlots.right(i).eval(stack);
        }
        map.put(keyCode.eval(stack), values.clone());
      }
    }

    @Override
    public List<Object> result(Stack stack) {
      final Map<String, Object> globalEnv = stack.currentEnv();
      // Save old values for all output names.
      final Object[] savedValues = new Object[outNames.size()];
      for (int j = 0; j < outNames.size(); j++) {
        savedValues[j] = globalEnv.get(outNames.get(j));
      }
      final Map<Object, List<Object>> map2;
      if (map.isEmpty()
          && keyCode instanceof Codes.TupleCode
          && ((Codes.TupleCode) keyCode).codes.isEmpty()) {
        map2 = ImmutableMap.of(ImmutableList.of(), ImmutableList.of());
      } else {
        //noinspection UnstableApiUsage
        map2 = Multimaps.asMap(map);
      }
      try {
        for (Map.Entry<Object, List<Object>> entry : map2.entrySet()) {
          final List list = (List) entry.getKey();
          // Set key vars in globalEnv so GetCode-based aggregate argument
          // expressions can read them.
          for (int j = 0; j < list.size(); j++) {
            globalEnv.put(keyNames.get(j), list.get(j));
          }
          // Compute all aggregates.
          final List<Object> rows = entry.getValue();
          final Object[] aggResults = new Object[aggregateCodes.size()];
          for (int j = 0; j < aggregateCodes.size(); j++) {
            aggResults[j] = aggregateCodes.get(j).apply(stack, rows);
          }
          // Put agg results; downstream rowSink sees key + all agg vars.
          for (int j = 0; j < aggResults.length; j++) {
            globalEnv.put(outNames.get(keyNames.size() + j), aggResults[j]);
          }
          rowSink.accept(stack);
        }
        return rowSink.result(stack);
      } finally {
        // Restore saved values.
        for (int j = 0; j < outNames.size(); j++) {
          final Object saved = savedValues[j];
          if (saved == null) {
            globalEnv.remove(outNames.get(j));
          } else {
            globalEnv.put(outNames.get(j), saved);
          }
        }
      }
    }
  }

  /** Implementation of {@link RowSink} for an {@code order} step. */
  private static class OrderRowSink extends BaseRowSink {
    final Code code;
    final Comparator comparator;
    /**
     * (Name, code) slots to capture scope variables during {@code
     * accept(Stack)}.
     */
    final ImmutablePairList<String, Code> inSlots;

    final List<Object> rows = new ArrayList<>();
    final Object @Nullable [] values;

    OrderRowSink(
        Code code,
        Comparator comparator,
        ImmutablePairList<String, Code> inSlots,
        RowSink rowSink) {
      super(rowSink);
      this.code = code;
      this.comparator = comparator;
      this.inSlots = inSlots;
      this.values = inSlots.size() == 1 ? null : new Object[inSlots.size()];
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start(
          "order", d -> d.arg("code", code).arg("sink", rowSink));
    }

    @Override
    public void accept(Stack stack) {
      // Use inSlots to capture scope variables from stack/env.
      if (inSlots.size() == 1) {
        rows.add(inSlots.right(0).eval(stack));
      } else {
        final Object[] row = new Object[inSlots.size()];
        for (int i = 0; i < inSlots.size(); i++) {
          row[i] = inSlots.right(i).eval(stack);
        }
        rows.add(row);
      }
    }

    @Override
    public int maxSlots() {
      return inSlots.size()
          + Slots.maxOf(
              Slots.maxOf(rowSink.maxSlots(), code), inSlots.rightList());
    }

    @Override
    public List<Object> result(Stack stack) {
      Stack s = stack.ensureSize(inSlots.size());
      final int savedTop = s.top;
      final Stack s2 = s; // effectively final for lambda
      rows.sort(
          (left, right) -> {
            final Object leftVal = code.eval(withRow(s2, left));
            s2.restore(savedTop);
            final Object rightVal = code.eval(withRow(s2, right));
            s2.restore(savedTop);
            return comparator.compare(leftVal, rightVal);
          });
      for (Object row : rows) {
        rowSink.accept(withRow(s, row));
        s.restore(savedTop);
      }
      return rowSink.result(stack);
    }

    /**
     * Pushes all per-row captured values back onto the stack, restoring the
     * scan-time context so that downstream {@code StackCode} nodes resolve
     * correctly.
     *
     * <p>All scope vars (both formerly stack-based and formerly env-based) are
     * now pushed as stack slots; no {@code globalEnv} extension is needed.
     */
    private Stack withRow(Stack s, Object row) {
      if (inSlots.size() == 1) {
        s.push(row);
      } else {
        final Object[] arr = (Object[]) row;
        for (int i = 0; i < inSlots.size(); i++) {
          s.push(arr[i]);
        }
      }
      return s;
    }
  }

  /**
   * Implementation of {@link RowSink} for a {@code yield} step.
   *
   * <p>If this is the last step, use instead a {@link CollectRowSink}. It is
   * more efficient; there is no downstream row sink; and a terminal yield step
   * is allowed to generate expressions that are not records. Non-record
   * expressions (e.g. {@code int} expressions) do not have a name, and
   * therefore the value cannot be passed via the {@link EvalEnv}.
   */
  private static class YieldRowSink extends BaseRowSink {
    final ImmutableList<Code> codes;
    final Object @Nullable [] values;
    /** Number of slots to pop before pushing the values. */
    final int popCount;

    /** Holds the popped slots' values while the downstream sink runs. */
    final Object[] popped;

    final int @Nullable [] ordinalSlots;

    YieldRowSink(
        ImmutableList<Code> codes,
        int popCount,
        int @Nullable [] ordinalSlots,
        RowSink rowSink) {
      super(rowSink);
      this.codes = codes;
      this.values = codes.size() == 1 ? null : new Object[codes.size()];
      this.popCount = popCount;
      this.popped = new Object[popCount];
      this.ordinalSlots = ordinalSlots;
    }

    @Override
    public void start(Stack stack) {
      if (ordinalSlots != null) {
        // The counter is shared with the codes that read it. Each execution
        // starts its own count, so a subquery that is evaluated once per row
        // of an enclosing query restarts at zero every time.
        ordinalSlots[0] = -1;
      }
      super.start(stack);
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start(
          "yield", d -> d.args("codes", codes).arg("sink", rowSink));
    }

    @Override
    public int maxSlots() {
      return codes.size() + Slots.maxOf(rowSink.maxSlots(), codes);
    }

    @Override
    public void accept(Stack stack) {
      Stack s = stack.ensureSize(codes.size());
      final int savedTop = s.top;
      // Evaluate all yield codes from the input stack before pushing any
      // value: simultaneous evaluation prevents one yield's value from
      // affecting another yield's expression, and keeps StackCode offsets
      // valid throughout.
      if (values == null) {
        final Object value = codes.get(0).eval(stack);
        pop(s, savedTop);
        s.push(value);
      } else {
        for (int i = 0; i < codes.size(); i++) {
          values[i] = codes.get(i).eval(stack);
        }
        pop(s, savedTop);
        for (Object v : values) {
          s.push(v);
        }
      }
      rowSink.accept(s);
      s.restore(savedTop);
      if (popCount > 0) {
        // The pushes overwrote the popped slots, and the sink upstream still
        // reads them: a scan reads its left row for every element it
        // iterates.
        System.arraycopy(popped, 0, s.slots, savedTop - popCount, popCount);
      }
    }

    private void pop(Stack s, int savedTop) {
      if (popCount > 0) {
        System.arraycopy(s.slots, savedTop - popCount, popped, 0, popCount);
        s.restore(savedTop - popCount);
      }
    }
  }

  /**
   * Implementation of {@link RowSink} that the last step of a {@code from}
   * writes into.
   */
  private static class CollectRowSink implements RowSink {
    final List<Object> list = new ArrayList<>();
    final Code code;
    final int @Nullable [] ordinalSlots;

    CollectRowSink(Code code, int @Nullable [] ordinalSlots) {
      this.code = requireNonNull(code);
      this.ordinalSlots = ordinalSlots;
    }

    @Override
    public Describer describe(Describer describer) {
      return describer.start("collect", d -> d.arg("", code));
    }

    @Override
    public int maxSlots() {
      return code.maxSlots();
    }

    @Override
    public void start(Stack stack) {
      list.clear();
      if (ordinalSlots != null) {
        ordinalSlots[0] = -1;
      }
    }

    @Override
    public void accept(Stack stack) {
      list.add(code.eval(stack));
    }

    @Override
    public List<Object> result(Stack stack) {
      return list;
    }
  }
}

// End RowSinks.java
