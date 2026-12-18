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
package net.hydromatic.morel.compile;

import static java.util.Objects.requireNonNull;
import static net.hydromatic.morel.type.PrimitiveType.BOOL;
import static net.hydromatic.morel.type.PrimitiveType.CHAR;
import static net.hydromatic.morel.type.PrimitiveType.INT;
import static net.hydromatic.morel.type.PrimitiveType.REAL;
import static net.hydromatic.morel.type.PrimitiveType.STRING;
import static net.hydromatic.morel.type.PrimitiveType.UNIT;
import static net.hydromatic.morel.type.PrimitiveType.WORD;
import static net.hydromatic.morel.util.Static.SKIP;
import static net.hydromatic.morel.util.Static.transformEager;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.ImmutableSortedMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import net.hydromatic.morel.eval.BuiltInExn;
import net.hydromatic.morel.eval.Session;
import net.hydromatic.morel.type.Binding;
import net.hydromatic.morel.type.DataType;
import net.hydromatic.morel.type.ForallType;
import net.hydromatic.morel.type.Keys;
import net.hydromatic.morel.type.PrimitiveType;
import net.hydromatic.morel.type.RecordType;
import net.hydromatic.morel.type.Type;
import net.hydromatic.morel.type.TypeSystem;
import net.hydromatic.morel.type.TypeVar;
import net.hydromatic.morel.util.PairList;
import org.jspecify.annotations.Nullable;

/** Built-in constants and functions. */
public enum BuiltIn {
  /**
   * Function "abs", of type "&alpha; &rarr; &alpha;" (where &alpha; must be
   * {@code int}, {@code real} or {@code decimal}).
   */
  ABS(
      "Top",
      "abs",
      PrimitiveType.INT,
      ts -> ts.forallType(1, h -> ts.fnType(h.get(0), h.get(0)))),

  /**
   * Infix operator "::" (list cons), of type "&alpha; * &alpha; list &rarr;
   * &alpha; list".
   */
  OP_CONS(
      "Top",
      "op ::",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.tupleType(h.get(0), ts.listType(h.get(0))),
                      ts.listType(h.get(0))))),

  /** Infix operator "=", of type "&alpha; * &alpha; &rarr; bool". */
  OP_EQ(
      "Top",
      "op =",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), BOOL))),

  /**
   * Infix operator "&ge;", of type "&alpha; * &alpha; &rarr; bool" (where
   * &alpha; must be comparable).
   */
  OP_GE(
      "Top",
      "op >=",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), BOOL))),

  /**
   * Infix operator "&gt;", of type "&alpha; * &alpha; &rarr; bool" (where
   * &alpha; must be comparable).
   */
  OP_GT(
      "Top",
      "op >",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), BOOL))),

  /**
   * Infix operator "&le;", of type "&alpha; * &alpha; &rarr; bool" (where
   * &alpha; must be comparable).
   */
  OP_LE(
      "Top",
      "op <=",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), BOOL))),

  /**
   * Infix operator "&lt;", of type "&alpha; * &alpha; &rarr; bool" (where
   * &alpha; must be comparable).
   */
  OP_LT(
      "Top",
      "op <",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), BOOL))),

  /** Infix operator "&lt;&gt;", of type "&alpha; * &alpha; &rarr; bool". */
  OP_NE(
      "Top",
      "op <>",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), BOOL))),

  /**
   * Infix operator "elem", of type "&alpha; * &alpha; collection &rarr; bool";
   * the collection is a list or a bag, whichever the argument is.
   */
  OP_ELEM(
      "Top",
      "op elem",
      ts ->
          ts.forallType(
              1,
              h -> ts.fnType(ts.tupleType(h.get(0), h.collection(0)), BOOL))),

  /**
   * Infix operator "notelem", of type "&alpha; * &alpha; collection &rarr;
   * bool"; the collection is a list or a bag, whichever the argument is.
   */
  OP_NOT_ELEM(
      "Top",
      "op notelem",
      ts ->
          ts.forallType(
              1,
              h -> ts.fnType(ts.tupleType(h.get(0), h.collection(0)), BOOL))),

  /**
   * Infix operator "-", of type "&alpha; * &alpha; &rarr; &alpha;" (where
   * &alpha; must be numeric).
   */
  OP_MINUS(
      "Top",
      "op -",
      PrimitiveType.INT,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), h.get(0)))),

  /**
   * Infix operator "+", of type "&alpha; * &alpha; &rarr; &alpha;" (where
   * &alpha; must be numeric).
   */
  OP_PLUS(
      "Top",
      "op +",
      PrimitiveType.INT,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), h.get(0)))),

  /**
   * Prefix operator "~", of type "&alpha; &rarr; &alpha;" (where &alpha; must
   * be numeric).
   */
  OP_NEGATE(
      "Top",
      "op ~",
      PrimitiveType.INT,
      ts -> ts.forallType(1, h -> ts.fnType(h.get(0), h.get(0)))),

  /**
   * Infix operator "-", of type "&alpha; * &alpha; &rarr; &alpha;" (where
   * &alpha; must be numeric).
   */
  OP_TIMES(
      "Top",
      "op *",
      PrimitiveType.INT,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), h.get(0)))),

  /**
   * Infix operator "div", of type "&alpha; * &alpha; &rarr; &alpha;" (where
   * &alpha; must be {@code int} or {@code word}).
   */
  OP_DIV(
      "Top",
      "op div",
      PrimitiveType.INT,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), h.get(0)))),

  /**
   * Infix operator "/", of type "&alpha; * &alpha; &rarr; &alpha;" (where
   * &alpha; must be {@code real} or {@code decimal}).
   */
  OP_DIVIDE(
      "Top",
      "op /",
      PrimitiveType.REAL,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), h.get(0)))),

  /**
   * Infix operator "mod", of type "&alpha; * &alpha; &rarr; &alpha;" (where
   * &alpha; must be {@code int} or {@code word}).
   */
  OP_MOD(
      "Top",
      "op mod",
      PrimitiveType.INT,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), h.get(0)))),

  // lint: sort until '##public' where '##[A-Z_]+\('

  /**
   * Function "Bag.all", of type "(&alpha; &rarr; bool) &rarr; &alpha; bag
   * &rarr; bool".
   *
   * <p>"all f b" applies f to each element x of the bag b, from left to right,
   * until {@code f x} evaluates to false; it returns false if such an x exists
   * and true otherwise. It is equivalent to not(exists (not o f) b)).
   */
  BAG_ALL(
      "Bag",
      "all",
      ts -> ts.forallType(1, h -> ts.fnType(h.predicate(0), h.bag(0), BOOL))),

  /**
   * Function "Bag.app", of type "(&alpha; &rarr; unit) &rarr; &alpha; bag
   * &rarr; unit".
   *
   * <p>"app f l" applies f to the elements of l, from left to right.
   */
  BAG_APP(
      "Bag",
      "app",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.fnType(h.get(0), UNIT), h.bag(0), UNIT))),

  /**
   * Operator "Bag.op @", of type "&alpha; bag * &alpha; bag &rarr; &alpha;
   * bag".
   *
   * <p>"l1 @ l2" returns the bag that is the concatenation of l1 and l2.
   */
  BAG_AT(
      "Bag",
      "@",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.bag(0), h.bag(0)), h.bag(0)))),

  /**
   * Function "Bag.concat", of type "&alpha; bag list &rarr; &alpha; bag".
   *
   * <p>"concat l" returns the bag that is the concatenation of all the bags in
   * l in order. {@code concat[b1,b2,...bn] = b1 @ b2 @ ... @ bn}
   */
  BAG_CONCAT(
      "Bag",
      "concat",
      ts -> ts.forallType(1, h -> ts.fnType(ts.listType(h.bag(0)), h.bag(0)))),

  /**
   * Function "Bag.drop", of type "&alpha; bag * int &rarr; &alpha; bag".
   *
   * <p>"drop (b, i)" returns what is left after dropping the first {@code i}
   * elements of the bag {@code b}.
   *
   * <p>It raises {@link net.hydromatic.morel.eval.BuiltInExn#SUBSCRIPT
   * Subscript} if i &lt; 0 or i &gt; length {@code b}.
   *
   * <p>It holds that {@code take(b, i) @ drop(b, i) = l} when 0 &le; i &le;
   * length b.
   *
   * <p>We also have {@code drop(b, length b) = []}.
   */
  BAG_DROP(
      "Bag",
      "drop",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.bag(0), INT), h.bag(0)))),

  /**
   * Function "Bag.exists", of type "(&alpha; &rarr; bool) &rarr; &alpha; bag
   * &rarr; bool".
   *
   * <p>"exists f b" applies f to each element x of the bag {@code b}, from left
   * to right, until {@code f x} evaluates to true; it returns true if such an x
   * exists and false otherwise.
   */
  BAG_EXISTS(
      "Bag",
      "exists",
      ts -> ts.forallType(1, h -> ts.fnType(h.predicate(0), h.bag(0), BOOL))),

  /**
   * Function "Bag.filter", of type "(&alpha; &rarr; bool) &rarr; &alpha; bag
   * &rarr; &alpha; bag".
   *
   * <p>"filter f b" applies {@code f} to each element {@code x} of {@code b},
   * from left to right, and returns the bag of those {@code x} for which {@code
   * f x} evaluated to true, in the same order as they occurred in the argument
   * bag.
   */
  BAG_FILTER(
      "Bag",
      "filter",
      ts ->
          ts.forallType(1, h -> ts.fnType(h.predicate(0), h.bag(0), h.bag(0)))),

  /**
   * Function "Bag.find", of type "(&alpha; &rarr; bool) &rarr; &alpha; bag
   * &rarr; &alpha; option".
   *
   * <p>"find f b" applies {@code f} to each element {@code x} of the bag {@code
   * b}, from left to right, until {@code f x} evaluates to true. It returns
   * SOME(x) if such an x exists; otherwise it returns NONE.
   */
  BAG_FIND(
      "Bag",
      "find",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(h.predicate(0), h.bag(0), h.option(0)))),

  /**
   * Function "Bag.fold", of type "(&alpha; * &beta; &rarr; &beta;) &rarr;
   * &beta; &rarr; &alpha; bag &rarr; &beta;".
   *
   * <p>"fold f init [x1, x2, ..., xn]" returns {@code f(xn,...,f(x2, f(x1,
   * init))...)} or {@code init} if the bag is empty.
   */
  BAG_FOLD(
      "Bag",
      "fold",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), h.get(1)),
                      h.get(1),
                      h.bag(0),
                      h.get(1)))),

  /**
   * Function "Bag.fromList" of type "&alpha; list &rarr; &alpha; bag".
   *
   * <p>{@code fromList l} creates a new bag from {@code l}, whose length is
   * {@code length l} and with the {@code i}<sup>th</sup> element of {@code l}
   * used as the {@code i}<sup>th</sup> element of the bag. If the length of the
   * list is greater than {@code maxLen}, then the {@link
   * net.hydromatic.morel.eval.BuiltInExn#SIZE Size} exception is raised.
   */
  BAG_FROM_LIST(
      "Bag",
      "fromList",
      ts -> ts.forallType(1, h -> ts.fnType(h.list(0), h.bag(0)))),

  /**
   * Function "Bag.getItem", of type "&alpha; bag &rarr; (&alpha; * &alpha; bag)
   * option".
   *
   * <p>"getItem l" returns {@code NONE} if the bag is empty, and {@code SOME(hd
   * l,tl l)} otherwise. This function is particularly useful for creating value
   * readers from bags of characters. For example, {@code Int.scan StringCvt.DEC
   * getItem} has the type {@code (int, char bag) StringCvt.reader} and can be
   * used to scan decimal integers from bags of characters.
   */
  BAG_GET_ITEM(
      "Bag",
      "getItem",
      true,
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      h.bag(0), ts.option(ts.tupleType(h.get(0), h.bag(0)))))),

  /**
   * Function "Bag.hd", of type "&alpha; bag &rarr; &alpha;".
   *
   * <p>"hd b" returns the first element of {@code b}. It raises {@link
   * net.hydromatic.morel.eval.BuiltInExn#EMPTY Empty} if {@code b} is nil.
   * Results are nondeterministic because bag elements are unordered.
   */
  BAG_HD(
      "Bag",
      "hd",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.bag(0), h.get(0)))),

  /**
   * Function "Bag.length", of type "&alpha; bag &rarr; int".
   *
   * <p>"length b" returns the number of elements in the bag {@code b}.
   */
  BAG_LENGTH(
      "Bag",
      "length",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.bag(0), INT))),

  /**
   * Function "Bag.map", of type "(&alpha; &rarr; &beta;) &rarr; &alpha; bag
   * &rarr; &beta; bag".
   *
   * <p>"map f b" applies f to each element of {@code b} from left to right,
   * returning the bag of results.
   */
  BAG_MAP(
      "Bag",
      "map",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), h.get(1)), h.bag(0), h.bag(1)))),

  /**
   * Function "Bag.mapPartial", of type "(&alpha; &rarr; &beta; option) &rarr;
   * &alpha; bag &rarr; &beta; bag".
   *
   * <p>"mapPartial f b" applies f to each element of {@code b} from left to
   * right, returning a bag of results, with SOME stripped, where f was defined.
   * f is not defined for an element of b if f applied to the element returns
   * NONE. The above expression is equivalent to: {@code ((map valOf) o (filter
   * isSome) o (map f)) b}
   */
  BAG_MAP_PARTIAL(
      "Bag",
      "mapPartial",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), h.option(1)), h.bag(0), h.bag(1)))),

  /**
   * Constant "Bag.nil", of type "&alpha; bag".
   *
   * <p>"nil" is the empty bag.
   */
  BAG_NIL("Bag", "nil", ts -> ts.forallType(1, h -> h.bag(0))),

  /**
   * Function "Bag.nth", of type "&alpha; bag * int &rarr; &alpha;".
   *
   * <p>"nth (l, i)" returns the {@code i}<sup>th</sup> element of the bag
   * {@code l}, counting from 0. It raises {@link
   * net.hydromatic.morel.eval.BuiltInExn#SUBSCRIPT Subscript} if {@code i < 0}
   * or {@code i >= length l}. We have {@code nth(l,0) = hd l}, ignoring
   * exceptions.
   */
  BAG_NTH(
      "Bag",
      "nth",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.bag(0), INT), h.get(0)))),

  /**
   * Function "Bag.null", of type "&alpha; bag &rarr; bool".
   *
   * <p>"null b" returns true if the bag {@code b} is empty.
   */
  BAG_NULL(
      "Bag",
      "null",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.bag(0), BOOL))),

  /**
   * Function "Bag.only", of type "&alpha; bag &rarr; &alpha;".
   *
   * <p>"only b" returns the only element of bag {@code b}. It raises {@link
   * net.hydromatic.morel.eval.BuiltInExn#EMPTY Empty} if {@code b} is empty,
   * {@link net.hydromatic.morel.eval.BuiltInExn#SIZE Size} if {@code b} has
   * more than one element.
   */
  BAG_ONLY(
      "Bag",
      "only",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.bag(0), h.get(0)))),

  /**
   * Function "Bag.partition", of type "(&alpha; &rarr; bool) &rarr; &alpha; bag
   * &rarr; &alpha; bag * &alpha; bag".
   *
   * <p>"partition f b" applies {@code f} to each element {@code x} of bag
   * {@code b}, from left to right, and returns a pair (pos, neg) where pos is
   * the bag of those x for which {@code f x} evaluated to true, and neg is the
   * bag of those for which {@code f x} evaluated to false. The elements of pos
   * and neg retain the same relative order they possessed in {@code b}.
   */
  BAG_PARTITION(
      "Bag",
      "partition",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      h.predicate(0),
                      h.bag(0),
                      ts.tupleType(h.bag(0), h.bag(0))))),

  /**
   * Function "Bag.tabulate", of type "int * (int &rarr; &alpha;) &rarr; &alpha;
   * bag".
   *
   * <p>"tabulate (n, f)" returns a bag of length n equal to {@code [f(0), f(1),
   * ..., f(n-1)]}, created from left to right. It raises {@link
   * net.hydromatic.morel.eval.BuiltInExn#SIZE Size} if n &lt; 0.
   */
  BAG_TABULATE(
      "Bag",
      "tabulate",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.tupleType(INT, ts.fnType(INT, h.get(0))), h.bag(0)))),

  /**
   * Function "Bag.take", of type "&alpha; bag * int &rarr; &alpha; bag".
   *
   * <p>"take (b, i)" returns the first i elements of the bag {@code b}. It
   * raises {@link net.hydromatic.morel.eval.BuiltInExn#SUBSCRIPT Subscript} if
   * i &lt; 0 or i &gt; length {@code b}. We have {@code take(l, length b) = b}.
   */
  BAG_TAKE(
      "Bag",
      "take",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.bag(0), INT), h.bag(0)))),

  /**
   * Function "Bag.tl", of type "&alpha; bag &rarr; &alpha; bag".
   *
   * <p>"tl b" returns all but the first element of {@code b}. It raises {@link
   * net.hydromatic.morel.eval.BuiltInExn#EMPTY empty} if b is nil. Results are
   * nondeterministic because bag elements are unordered.
   */
  BAG_TL(
      "Bag",
      "tl",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.bag(0), h.bag(0)))),

  /**
   * Function "Bag.toList" of type "&alpha; bag &rarr; &alpha; list".
   *
   * <p>{@code toList b} creates a new list from {@code b}, whose length is
   * {@code length b} and with the {@code i}<sup>th</sup> element of {@code b}
   * used as the {@code i}<sup>th</sup> element of the list. If the length of
   * the bag is greater than {@code maxLen}, then the {@link
   * net.hydromatic.morel.eval.BuiltInExn#SIZE Size} exception is raised. The
   * order of the list is nondeterministic because bag elements are unordered.
   */
  BAG_TO_LIST(
      "Bag",
      "toList",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.bag(0), h.list(0)))),

  /**
   * Function "Bool.andalso", of type "bool * bool &rarr; bool".
   *
   * <p>"andalso (b1, b2)" returns the logical conjunction of <em>b1</em> and
   * <em>b2</em>. Unlike the {@code andalso} keyword, this is a function and so
   * always evaluates both arguments.
   */
  BOOL_ANDALSO(
      "Bool", "andalso", ts -> ts.fnType(ts.tupleType(BOOL, BOOL), BOOL)),

  /**
   * Function "Bool.fromString", of type "string &rarr; bool option".
   *
   * <p>"fromString s" scans a bool value from the string s. Returns {@code SOME
   * true} if s is "true", {@code SOME false} if s is "false", and {@code NONE}
   * otherwise.
   */
  BOOL_FROM_STRING(
      "Bool", "fromString", ts -> ts.fnType(STRING, ts.option(BOOL))),

  /**
   * Function "Bool.implies", of type "bool * bool &rarr; bool".
   *
   * <p>"implies (b1, b2)" returns the logical implication of <em>b1</em> and
   * <em>b2</em>; that is, false only if <em>b1</em> is true and <em>b2</em> is
   * false. Unlike the {@code implies} keyword, this is a function and so always
   * evaluates both arguments.
   */
  BOOL_IMPLIES(
      "Bool", "implies", ts -> ts.fnType(ts.tupleType(BOOL, BOOL), BOOL)),

  /**
   * Function "Bool.not", of type "bool &rarr; bool".
   *
   * <p>"not b" returns the logical negation of the boolean value <em>b</em>.
   */
  BOOL_NOT("Bool", "not", true, ts -> ts.fnType(BOOL, BOOL)),

  /**
   * Operator "Bool.=", of type "bool * bool &rarr; bool".
   *
   * <p>"b1 = b2" returns true if <em>b1</em> and <em>b2</em> are equal.
   */
  BOOL_OP_EQ("Bool", "=", ts -> ts.fnType(ts.tupleType(BOOL, BOOL), BOOL)),

  /**
   * Operator "Bool.&gt;", of type "bool * bool &rarr; bool".
   *
   * <p>"b1 &gt; b2" returns true if <em>b1</em> is true and <em>b2</em> is
   * false (treating false as less than true).
   */
  BOOL_OP_GT("Bool", ">", ts -> ts.fnType(ts.tupleType(BOOL, BOOL), BOOL)),

  /**
   * Operator "Bool.&lt;", of type "bool * bool &rarr; bool".
   *
   * <p>"b1 &lt; b2" returns true if <em>b1</em> is false and <em>b2</em> is
   * true (treating false as less than true).
   */
  BOOL_OP_LT("Bool", "<", ts -> ts.fnType(ts.tupleType(BOOL, BOOL), BOOL)),

  /**
   * Operator "Bool.&lt;&gt;", of type "bool * bool &rarr; bool".
   *
   * <p>"b1 &lt;&gt; b2" returns true if <em>b1</em> and <em>b2</em> are not
   * equal.
   */
  BOOL_OP_NE("Bool", "<>", ts -> ts.fnType(ts.tupleType(BOOL, BOOL), BOOL)),

  /**
   * Function "Bool.orelse", of type "bool * bool &rarr; bool".
   *
   * <p>"orelse (b1, b2)" returns the logical disjunction of <em>b1</em> and
   * <em>b2</em>. Unlike the {@code orelse} keyword, this is a function and so
   * always evaluates both arguments.
   */
  BOOL_ORELSE(
      "Bool", "orelse", ts -> ts.fnType(ts.tupleType(BOOL, BOOL), BOOL)),

  /**
   * Function "Bool.scan", of type "(char, &alpha;) reader &rarr; (bool,
   * &alpha;) reader".
   *
   * <p>"scan getc strm" returns "SOME (b, rest)" if "strm" starts, after any
   * whitespace, with "true" or "false"; "NONE" otherwise.
   */
  BOOL_SCAN(
      "Bool",
      "scan",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.reader(CHAR, h.get(0)), ts.reader(BOOL, h.get(0))))),

  /**
   * Function "Bool.toString", of type "bool &rarr; string".
   *
   * <p>"toString b" returns the string representation of <em>b</em>, either
   * "true" or "false".
   */
  BOOL_TO_STRING("Bool", "toString", true, ts -> ts.fnType(BOOL, STRING)),

  /**
   * Function "Char.chr" of type "int &rarr; char".
   *
   * <p>"chr i" returns the character whose code is {@code i}. Raises {@link
   * BuiltInExn#CHR Chr} if {@code i < 0 or i > maxOrd}.
   */
  CHAR_CHR("Char", "chr", ts -> ts.fnType(INT, CHAR)),

  /**
   * Function "Char.compare" of type "char * char &rarr; order".
   *
   * <p>"compare (c, d)" returns {@code LESS}, {@code EQUAL}, or {@code
   * GREATER}, depending on whether {@code c} precedes, equals, or follows
   * {@code d} in the character ordering.
   */
  CHAR_COMPARE(
      "Char",
      "compare",
      true,
      ts -> ts.fnType(ts.tupleType(CHAR, CHAR), ts.order())),

  /**
   * Function "Char.contains" of type "string &rarr; char &rarr; bool".
   *
   * <p>"contains s c" returns true if character {@code c} occurs in the string
   * s; false otherwise. The function, when applied to s, builds a table and
   * returns a function which uses table lookup to decide whether a given
   * character is in the string or not. Hence, it is relatively expensive to
   * compute {@code val p = contains s} but very fast to compute {@code p(c)}
   * for any given character.
   */
  CHAR_CONTAINS("Char", "contains", ts -> ts.fnType(STRING, CHAR, BOOL)),

  /**
   * Function "Char.fromCString" of type "string &rarr; char option".
   *
   * <p>"fromCString s" attempts to scan a character or C escape sequence from
   * the string {@code s}. Does not skip leading whitespace. For instance,
   * {@code fromString "\\065"} equals {@code #"A"}.
   */
  CHAR_FROM_CSTRING(
      "Char", "fromCString", ts -> ts.fnType(STRING, ts.option(CHAR))),

  /**
   * Function "Char.fromInt" of type "int &rarr; char option".
   *
   * <p>"fromInt i" returns {@code SOME c} where {@code c} is the character
   * whose code is {@code i}, or {@code NONE} if {@code i} is not in the range
   * {@code 0 .. maxOrd}.
   */
  CHAR_FROM_INT("Char", "fromInt", ts -> ts.fnType(INT, ts.option(CHAR))),

  /**
   * Function "Char.fromString" of type "string &rarr; char option".
   *
   * <p>"fromString s" attempts to scan a character or ML escape sequence from
   * the string {@code s}. Does not skip leading whitespace. For instance,
   * {@code fromString "\\065"} equals {@code #"A"}.
   */
  CHAR_FROM_STRING(
      "Char", "fromString", ts -> ts.fnType(STRING, ts.option(CHAR))),

  /**
   * Function "Char.isAlpha" of type "char &rarr; bool".
   *
   * <p>"isAlpha c" returns true if {@code c} is a letter (lowercase or
   * uppercase).
   */
  CHAR_IS_ALPHA("Char", "isAlpha", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isAlphaNum" of type "char &rarr; bool".
   *
   * <p>"isAlphaNum c" returns true if {@code c} is alphanumeric (a letter or a
   * decimal digit).
   */
  CHAR_IS_ALPHA_NUM("Char", "isAlphaNum", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isAscii" of type "char &rarr; bool".
   *
   * <p>"isAscii c" returns true if {@code 0 <= ord c <= 127}.
   */
  CHAR_IS_ASCII("Char", "isAscii", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isCntrl" of type "char &rarr; bool".
   *
   * <p>"isCntrl c" returns true if {@code c} is a control character, that is,
   * if {@code not (isPrint c)}.
   */
  CHAR_IS_CNTRL("Char", "isCntrl", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isDigit" of type "char &rarr; bool".
   *
   * <p>"isDigit c" returns true if {@code c} is a decimal digit (0 to 9).
   */
  CHAR_IS_DIGIT("Char", "isDigit", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isGraph" of type "char &rarr; bool".
   *
   * <p>"isGraph c" returns true if {@code c} is a graphical character, that is,
   * it is printable and not a whitespace character.
   */
  CHAR_IS_GRAPH("Char", "isGraph", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isHexDigit" of type "char &rarr; bool".
   *
   * <p>"isHexDigit c" returns true if {@code c} is a hexadecimal digit (0 to 9
   * or a to f or A to F).
   */
  CHAR_IS_HEX_DIGIT("Char", "isHexDigit", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isLower" of type "char &rarr; bool".
   *
   * <p>"isLower c" returns true if {@code c} is a lowercase letter (a to z).
   */
  CHAR_IS_LOWER("Char", "isLower", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isOctDigit" of type "char &rarr; bool".
   *
   * <p>"isOctDigit c" returns true if {@code c} is an octal digit (0 to 7).
   */
  CHAR_IS_OCT_DIGIT("Char", "isOctDigit", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isPrint" of type "char &rarr; bool".
   *
   * <p>"isPrint c" returns true if {@code c} is a printable character (space or
   * visible).
   */
  CHAR_IS_PRINT("Char", "isPrint", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isPunct" of type "char &rarr; bool".
   *
   * <p>"isPunct c" returns true if {@code c} is a punctuation character, that
   * is, graphical but not alphanumeric.
   */
  CHAR_IS_PUNCT("Char", "isPunct", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isSpace" of type "char &rarr; bool".
   *
   * <p>"isSpace c" returns true if {@code c} is a whitespace character (blank,
   * newline, tab, vertical tab, new page).
   */
  CHAR_IS_SPACE("Char", "isSpace", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Function "Char.isUpper" of type "char &rarr; bool".
   *
   * <p>"isUpper c" returns true if {@code c} is an uppercase letter (A to Z).
   */
  CHAR_IS_UPPER("Char", "isUpper", true, ts -> ts.fnType(CHAR, BOOL)),

  /**
   * Constant "Char.maxChar", of type "char".
   *
   * <p>The greatest character in the ordering &lt;.
   */
  CHAR_MAX_CHAR("Char", "maxChar", ts -> CHAR),

  /**
   * Constant "Char.maxOrd", of type "int".
   *
   * <p>The greatest character code; equals {@code ord(maxChar)}.
   */
  CHAR_MAX_ORD("Char", "maxOrd", ts -> INT),

  /**
   * Constant "Char.minChar", of type "char".
   *
   * <p>The least character in the ordering &lt;.
   */
  CHAR_MIN_CHAR("Char", "minChar", ts -> CHAR),

  /**
   * Function "Char.notContains" of type "string &rarr; char &rarr; bool".
   *
   * <p>"notContains s c" returns true if character {@code c} does not occur in
   * the string s; false otherwise. Works by construction of a lookup table in
   * the same way as {@link #CHAR_CONTAINS}.
   */
  CHAR_NOT_CONTAINS("Char", "notContains", ts -> ts.fnType(STRING, CHAR, BOOL)),

  /**
   * Operator "Char.=", of type "char * char &rarr; bool".
   *
   * <p>"c1 = c2" returns true if {@code c1} and {@code c2} are the same
   * character.
   */
  CHAR_OP_EQ("Char", "=", ts -> ts.fnType(ts.tupleType(CHAR, CHAR), BOOL)),

  /**
   * Operator "Char.&gt;=", of type "char * char &rarr; bool".
   *
   * <p>"c1 &ge; c2" returns true if {@code ord(c1)} &ge; {@code ord(c2)}.
   */
  CHAR_OP_GE("Char", ">=", ts -> ts.fnType(ts.tupleType(CHAR, CHAR), BOOL)),

  /**
   * Operator "Char.&gt;", of type "char * char &rarr; bool".
   *
   * <p>"c1 &gt; c2" returns true if {@code ord(c1)} &gt; {@code ord(c2)}.
   */
  CHAR_OP_GT("Char", ">", ts -> ts.fnType(ts.tupleType(CHAR, CHAR), BOOL)),

  /**
   * Operator "Char.&lt;=", of type "char * char &rarr; bool".
   *
   * <p>"c1 &le; c2" returns true if {@code ord(c1)} &le; {@code ord(c2)}.
   */
  CHAR_OP_LE("Char", "<=", ts -> ts.fnType(ts.tupleType(CHAR, CHAR), BOOL)),

  /**
   * Operator "Char.&lt;", of type "char * char &rarr; bool".
   *
   * <p>"c1 &lt; c2" returns true if {@code ord(c1)} &lt; {@code ord(c2)}.
   */
  CHAR_OP_LT("Char", "<", ts -> ts.fnType(ts.tupleType(CHAR, CHAR), BOOL)),

  /**
   * Operator "Char.&lt;&gt;", of type "char * char &rarr; bool".
   *
   * <p>"c1 &lt;&gt; c2" returns true if {@code c1} and {@code c2} are different
   * characters.
   */
  CHAR_OP_NE("Char", "<>", ts -> ts.fnType(ts.tupleType(CHAR, CHAR), BOOL)),

  /**
   * Function "Char.ord" of type "char &rarr; int".
   *
   * <p>"ord c" returns the code of character {@code c}.
   */
  CHAR_ORD("Char", "ord", true, ts -> ts.fnType(CHAR, INT)),

  /**
   * Function "Char.pred" of type "char &rarr; char".
   *
   * <p>"pred c" returns the character immediately preceding {@code c}, or
   * raises {@link BuiltInExn#CHR Chr} if {@code c = minChar}.
   */
  CHAR_PRED("Char", "pred", true, ts -> ts.fnType(CHAR, CHAR)),

  /**
   * Function "Char.scan" of type "(char, 'a) reader &rarr; (char, 'a) reader".
   *
   * <p>"scan getc strm" scans a character, or an SML escape sequence denoting a
   * character, from a prefix of the character stream {@code strm}. It does not
   * skip leading whitespace; a space is a character like any other. It returns
   * {@code SOME (c, rest)}, where {@code c} is the character scanned and {@code
   * rest} is the rest of the stream, or {@code NONE} if the stream does not
   * start with a character or starts with an ill-formed escape sequence. An
   * escaped formatting sequence (a backslash, whitespace, and a backslash) is
   * skipped, and the character after it is scanned.
   */
  CHAR_SCAN(
      "Char",
      "scan",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.reader(CHAR, h.get(0)), ts.reader(CHAR, h.get(0))))),

  /**
   * Function "Char.succ" of type "char &rarr; char".
   *
   * <p>"succ c" returns the character immediately following {@code c} in the
   * ordering, or raises {@link BuiltInExn#CHR Chr} if {@code c = maxChar}. When
   * defined, {@code succ c} is equivalent to {@code chr(ord c + 1)}.
   */
  CHAR_SUCC("Char", "succ", true, ts -> ts.fnType(CHAR, CHAR)),

  /**
   * Function "Char.toCString" of type "char &rarr; string".
   *
   * <p>"toCString c" returns a string consisting of the character {@code c}, if
   * {@code c} is printable, else an C escape sequence corresponding to {@code
   * c}. A printable character is mapped to a one-character string; bell,
   * backspace, tab, newline, vertical tab, form feed, and carriage return are
   * mapped to the two-character strings "\\a", "\\b", "\\t", "\\n", "\\v",
   * "\\f", and "\\r"; other characters are mapped to four-character strings of
   * the form "\\ooo", where ooo are three octal digits representing the
   * character code. For instance,
   *
   * <ul>
   *   <li>{@code toCString #"A"} equals {@code "A"}
   *   <li>{@code toCString #"A"} equals {@code "A"}
   *   <li>{@code toCString #"\\"} equals {@code "\\\\"}
   *   <li>{@code toCString #"\""} equals {@code "\\\""}
   *   <li>{@code toCString (chr 0)} equals {@code "\\000"}
   *   <li>{@code toCString (chr 1)} equals {@code "\\001"}
   *   <li>{@code toCString (chr 6)} equals {@code "\\006"}
   *   <li>{@code toCString (chr 7)} equals {@code "\\a"}
   *   <li>{@code toCString (chr 8)} equals {@code "\\b"}
   *   <li>{@code toCString (chr 9)} equals {@code "\\t"}
   *   <li>{@code toCString (chr 10)} equals {@code "\\n"}
   *   <li>{@code toCString (chr 11)} equals {@code "\\v"}
   *   <li>{@code toCString (chr 12)} equals {@code "\\f"}
   *   <li>{@code toCString (chr 13)} equals {@code "\\r"}
   *   <li>{@code toCString (chr 14)} equals {@code "\\016"}
   *   <li>{@code toCString (chr 127)} equals {@code "\\177"}
   *   <li>{@code toCString (chr 128)} equals {@code "\\200"}
   * </ul>
   */
  CHAR_TO_CSTRING("Char", "toCString", true, ts -> ts.fnType(CHAR, STRING)),

  /**
   * Function "Char.toLower" of type "char &rarr; char".
   *
   * <p>"toLower c" returns the lowercase letter corresponding to {@code c}, if
   * {@code c} is a letter (a to z or A to Z); otherwise returns {@code c}.
   */
  CHAR_TO_LOWER("Char", "toLower", true, ts -> ts.fnType(CHAR, CHAR)),

  /**
   * Function "Char.toString" of type "char &rarr; string".
   *
   * <p>"toString c" returns a string consisting of the character {@code c}, if
   * {@code c} is printable, else an ML escape sequence corresponding to {@code
   * c}. A printable character is mapped to a one-character string; bell,
   * backspace, tab, newline, vertical tab, form feed, and carriage return are
   * mapped to the two-character strings "\\a", "\\b", "\\t", "\\n", "\\v",
   * "\\f", and "\\r"; other characters with code less than 32 are mapped to
   * three-character strings of the form "\\^Z", and characters with codes 127
   * through 255 are mapped to four-character strings of the form "\\ddd", where
   * ddd are three decimal digits representing the character code. For instance,
   *
   * <ul>
   *   <li>{@code toString #"A"} equals "A"
   *   <li>{@code toString #"\\"} equals "\\\\"
   *   <li>{@code toString #"\""} equals "\\\""
   *   <li>{@code toString (chr 0)} equals "\\^@"
   *   <li>{@code toString (chr 1)} equals "\\^A"
   *   <li>{@code toString (chr 6)} equals "\\^F"
   *   <li>{@code toString (chr 7)} equals "\\a"
   *   <li>{@code toString (chr 8)} equals "\\b"
   *   <li>{@code toString (chr 9)} equals "\\t"
   *   <li>{@code toString (chr 10)} equals "\\n"
   *   <li>{@code toString (chr 11)} equals "\\v"
   *   <li>{@code toString (chr 12)} equals "\\f"
   *   <li>{@code toString (chr 13)} equals "\\r"
   *   <li>{@code toString (chr 14)} equals "\\^N"
   *   <li>{@code toString (chr 127)} equals "\\127"
   *   <li>{@code toString (chr 128)} equals "\\128"
   * </ul>
   */
  CHAR_TO_STRING("Char", "toString", true, ts -> ts.fnType(CHAR, STRING)),

  /**
   * Function "Char.toUpper" of type "char &rarr; char".
   *
   * <p>"toUpper c" returns the uppercase letter corresponding to {@code c}, if
   * {@code c} is a letter (a to z or A to Z); otherwise returns {@code c}.
   */
  CHAR_TO_UPPER("Char", "toUpper", true, ts -> ts.fnType(CHAR, CHAR)),

  /**
   * Function "Datalog.execute", of type "string &rarr; variant".
   *
   * <p>Executes a Datalog program and returns formatted output as a variant.
   */
  DATALOG_EXECUTE(
      "Datalog",
      "execute",
      ts -> ts.fnType(STRING, ts.lookup(Datatype.VARIANT))),

  /**
   * Function "Datalog.translate", of type "string &rarr; string option".
   *
   * <p>Translates a Datalog program to Morel source code, returning SOME(code)
   * if valid or NONE if invalid.
   */
  DATALOG_TRANSLATE(
      "Datalog", "translate", ts -> ts.fnType(STRING, ts.option(STRING))),

  /**
   * Function "Datalog.validate", of type "string &rarr; string".
   *
   * <p>Validates a Datalog program and returns type information or error
   * message.
   */
  DATALOG_VALIDATE("Datalog", "validate", ts -> ts.fnType(STRING, STRING)),

  /** Function "Date.compare", of type "date * date &rarr; order". */
  DATE_COMPARE(
      "Date",
      "compare",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(ts.lookup(Eqtype.DATE), ts.lookup(Eqtype.DATE)),
              ts.order())),

  /**
   * Function "Date.date", of type "{day:int, hour:int, minute:int, month:month,
   * offset:time option, second:int, year:int} &rarr; date".
   *
   * <p>A day, hour, minute or second outside its usual range carries into the
   * field above it, as it does in C's {@code mktime}: day 32 of March is April
   * 1, day 0 is the last day of February, and hour 25 is hour 1 of the next
   * day. It raises {@link BuiltInExn#DATE Date} if the year is so far out of
   * range that there is no such date.
   */
  DATE_DATE(
      "Date",
      "date",
      ts ->
          ts.fnType(
              ts.recordType(
                  RecordType.map(
                      "day",
                      INT,
                      "hour",
                      INT,
                      "minute",
                      INT,
                      "month",
                      ts.lookup(Datatype.DATE_MONTH),
                      "offset",
                      ts.option(ts.lookup(Eqtype.TIME)),
                      "second",
                      INT,
                      "year",
                      INT)),
              ts.lookup(Eqtype.DATE))),

  /** Function "Date.day", of type "date &rarr; int". */
  DATE_DAY("Date", "day", true, ts -> ts.fnType(ts.lookup(Eqtype.DATE), INT)),

  /** Function "Date.fmt", of type "string &rarr; date &rarr; string". */
  DATE_FMT(
      "Date",
      "fmt",
      ts -> ts.fnType(STRING, ts.fnType(ts.lookup(Eqtype.DATE), STRING))),

  /** Function "Date.fromString", of type "string &rarr; date option". */
  DATE_FROM_STRING(
      "Date",
      "fromString",
      ts -> ts.fnType(STRING, ts.option(ts.lookup(Eqtype.DATE)))),

  /** Function "Date.fromTimeLocal", of type "time &rarr; date". */
  DATE_FROM_TIME_LOCAL(
      "Date",
      "fromTimeLocal",
      ts -> ts.fnType(ts.lookup(Eqtype.TIME), ts.lookup(Eqtype.DATE))),

  /** Function "Date.fromTimeUniv", of type "time &rarr; date". */
  DATE_FROM_TIME_UNIV(
      "Date",
      "fromTimeUniv",
      ts -> ts.fnType(ts.lookup(Eqtype.TIME), ts.lookup(Eqtype.DATE))),

  /** Function "Date.hour", of type "date &rarr; int". */
  DATE_HOUR("Date", "hour", true, ts -> ts.fnType(ts.lookup(Eqtype.DATE), INT)),

  /** Function "Date.isDst", of type "date &rarr; bool option". */
  DATE_IS_DST(
      "Date",
      "isDst",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DATE), ts.option(BOOL))),

  /** Function "Date.localOffset", of type "unit &rarr; time". */
  DATE_LOCAL_OFFSET(
      "Date", "localOffset", ts -> ts.fnType(UNIT, ts.lookup(Eqtype.TIME))),

  /** Function "Date.minute", of type "date &rarr; int". */
  DATE_MINUTE(
      "Date", "minute", true, ts -> ts.fnType(ts.lookup(Eqtype.DATE), INT)),

  /**
   * Function "Date.month", of type "date &rarr; month".
   *
   * <p>Named DATE_MONTH_FN to avoid clashing with {@link Datatype#DATE_MONTH}.
   */
  DATE_MONTH_FN(
      "Date",
      "month",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DATE), ts.lookup(Datatype.DATE_MONTH))),

  /**
   * Function "Date.scan" of type "(char, 'a) reader &rarr; (date, 'a) reader".
   *
   * <p>"scan getc strm" reads a date from a prefix of the character stream
   * {@code strm}, in the format "Www Mmm DD HH:MM:SS YYYY" produced by {@link
   * #DATE_TO_STRING toString}. It does not skip leading whitespace, the fields
   * are separated by exactly one space, and the day may be written with a
   * leading zero or a leading space. The weekday must be a valid name but is
   * otherwise ignored; the weekday of the result is determined by the date.
   * Fields that are out of range are normalized, as in {@link #DATE_DATE date}.
   */
  DATE_SCAN(
      "Date",
      "scan",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.reader(CHAR, h.get(0)),
                      ts.reader(ts.lookup(Eqtype.DATE), h.get(0))))),

  /** Function "Date.second", of type "date &rarr; int". */
  DATE_SECOND(
      "Date", "second", true, ts -> ts.fnType(ts.lookup(Eqtype.DATE), INT)),

  /**
   * Function "Date.toString", of type "date &rarr; string".
   *
   * <p>Formats a date as "Www Mmm DD HH:MM:SS YYYY", for example "Thu Jan 01
   * 00:00:00 1970". The day is padded with a zero; the "%c" format code of
   * {@link #DATE_FMT fmt} pads it with a space.
   */
  DATE_TO_STRING(
      "Date",
      "toString",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DATE), STRING)),

  /** Function "Date.toTime", of type "date &rarr; time". */
  DATE_TO_TIME(
      "Date",
      "toTime",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DATE), ts.lookup(Eqtype.TIME))),

  /** Function "Date.weekDay", of type "date &rarr; weekday". */
  DATE_WEEK_DAY(
      "Date",
      "weekDay",
      true,
      ts ->
          ts.fnType(ts.lookup(Eqtype.DATE), ts.lookup(Datatype.DATE_WEEKDAY))),

  /** Function "Date.year", of type "date &rarr; int". */
  DATE_YEAR("Date", "year", true, ts -> ts.fnType(ts.lookup(Eqtype.DATE), INT)),

  /** Function "Date.yearDay", of type "date &rarr; int". */
  DATE_YEAR_DAY(
      "Date", "yearDay", true, ts -> ts.fnType(ts.lookup(Eqtype.DATE), INT)),

  /**
   * Function "Decimal.abs", of type "decimal &rarr; decimal".
   *
   * <p>Returns the absolute value of {@code d}.
   */
  DECIMAL_ABS(
      "Decimal",
      "abs",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL))),

  /**
   * Function "Decimal.ceil", of type "decimal &rarr; int".
   *
   * <p>Returns the smallest {@code int} not less than {@code d}. Raises {@code
   * Overflow} if the result is not representable as an {@code int}.
   */
  DECIMAL_CEIL(
      "Decimal", "ceil", true, ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), INT)),

  /**
   * Function "Decimal.compare", of type "decimal * decimal &rarr; order".
   *
   * <p>Returns {@code LESS}, {@code EQUAL}, or {@code GREATER} according to
   * whether {@code x} is less than, equal to, or greater than {@code y}.
   */
  DECIMAL_COMPARE(
      "Decimal",
      "compare",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              ts.order())),

  /**
   * Function "Decimal.decimal", of type "string &rarr; decimal".
   *
   * <p>"decimal s" converts the string {@code s} to a decimal. Raises {@code
   * Domain} if {@code s} is not a valid decimal, or if its value cannot be
   * represented exactly. If {@code s} is a string literal, the conversion
   * occurs at compile time, and an invalid literal is a compile error.
   */
  DECIMAL_DECIMAL(
      "Decimal", "decimal", ts -> ts.fnType(STRING, ts.lookup(Eqtype.DECIMAL))),

  /**
   * Operator "Decimal./", of type "decimal * decimal &rarr; decimal".
   *
   * <p>"x / y" returns the quotient of {@code x} and {@code y}, rounded
   * half-even to 34 significant digits. Raises {@code Div} if {@code y} is
   * zero, {@code Overflow} if the result is too large.
   */
  DECIMAL_DIVIDE(
      "Decimal",
      "/",
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              ts.lookup(Eqtype.DECIMAL))),

  /**
   * Function "Decimal.floor", of type "decimal &rarr; int".
   *
   * <p>Returns the largest {@code int} not larger than {@code d}. Raises {@code
   * Overflow} if the result is not representable as an {@code int}.
   */
  DECIMAL_FLOOR(
      "Decimal",
      "floor",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), INT)),

  /**
   * Function "Decimal.fmt", of type "StringCvt.realfmt &rarr; decimal &rarr;
   * string".
   *
   * <p>"fmt spec d" converts {@code d} to a string according to {@code spec},
   * as {@code Real.fmt} does, but rounding half-even. Raises {@code Size} if
   * {@code spec} is an invalid precision.
   */
  DECIMAL_FMT(
      "Decimal",
      "fmt",
      ts ->
          ts.fnType(
              ts.lookup(Datatype.STRING_CVT_REALFMT),
              ts.fnType(ts.lookup(Eqtype.DECIMAL), STRING))),

  /**
   * Function "Decimal.fromInt", of type "int &rarr; decimal".
   *
   * <p>Converts an {@code int} to a decimal.
   */
  DECIMAL_FROM_INT(
      "Decimal", "fromInt", ts -> ts.fnType(INT, ts.lookup(Eqtype.DECIMAL))),

  /**
   * Function "Decimal.fromReal", of type "real &rarr; decimal".
   *
   * <p>Converts {@code r} to the decimal with the fewest digits that converts
   * back to {@code r}. Raises {@code Domain} if {@code r} is NaN, {@code
   * Overflow} if {@code r} is infinite.
   */
  DECIMAL_FROM_REAL(
      "Decimal", "fromReal", ts -> ts.fnType(REAL, ts.lookup(Eqtype.DECIMAL))),

  /**
   * Function "Decimal.fromString", of type "string &rarr; decimal option".
   *
   * <p>Parses a decimal from a prefix of {@code s}, after skipping initial
   * whitespace. Returns {@code SOME d} if successful, {@code NONE} otherwise.
   * Unlike {@link #DECIMAL_DECIMAL decimal}, rounds a value with more than 34
   * significant digits. Raises {@code Overflow} if the value is too large.
   */
  DECIMAL_FROM_STRING(
      "Decimal",
      "fromString",
      ts -> ts.fnType(STRING, ts.option(ts.lookup(Eqtype.DECIMAL)))),

  /**
   * Function "Decimal.max", of type "decimal * decimal &rarr; decimal".
   *
   * <p>Returns the larger of the arguments.
   */
  DECIMAL_MAX(
      "Decimal",
      "max",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              ts.lookup(Eqtype.DECIMAL))),

  /**
   * Constant "Decimal.maxFinite", of type "decimal".
   *
   * <p>The largest decimal value, 9.999999999999999999999999999999999E6144.
   */
  DECIMAL_MAX_FINITE("Decimal", "maxFinite", ts -> ts.lookup(Eqtype.DECIMAL)),

  /**
   * Function "Decimal.min", of type "decimal * decimal &rarr; decimal".
   *
   * <p>Returns the smaller of the arguments.
   */
  DECIMAL_MIN(
      "Decimal",
      "min",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              ts.lookup(Eqtype.DECIMAL))),

  /**
   * Constant "Decimal.minPos", of type "decimal".
   *
   * <p>The smallest positive decimal value, 1E~6176.
   */
  DECIMAL_MIN_POS("Decimal", "minPos", ts -> ts.lookup(Eqtype.DECIMAL)),

  /**
   * Operator "Decimal.&gt;=", of type "decimal * decimal &rarr; bool".
   *
   * <p>"x &gt;= y" returns whether {@code x} is greater than or equal to {@code
   * y}.
   */
  DECIMAL_OP_GE(
      "Decimal",
      ">=",
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              BOOL)),

  /**
   * Operator "Decimal.&gt;", of type "decimal * decimal &rarr; bool".
   *
   * <p>"x &gt; y" returns whether {@code x} is greater than {@code y}.
   */
  DECIMAL_OP_GT(
      "Decimal",
      ">",
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              BOOL)),

  /**
   * Operator "Decimal.&lt;=", of type "decimal * decimal &rarr; bool".
   *
   * <p>"x &lt;= y" returns whether {@code x} is less than or equal to {@code
   * y}.
   */
  DECIMAL_OP_LE(
      "Decimal",
      "<=",
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              BOOL)),

  /**
   * Operator "Decimal.&lt;", of type "decimal * decimal &rarr; bool".
   *
   * <p>"x &lt; y" returns whether {@code x} is less than {@code y}.
   */
  DECIMAL_OP_LT(
      "Decimal",
      "<",
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              BOOL)),

  /**
   * Operator "Decimal.-", of type "decimal * decimal &rarr; decimal".
   *
   * <p>"x - y" returns the difference of {@code x} and {@code y}. Raises {@code
   * Overflow} if the result is too large.
   */
  DECIMAL_OP_MINUS(
      "Decimal",
      "-",
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              ts.lookup(Eqtype.DECIMAL))),

  /**
   * Operator "Decimal.~", of type "decimal &rarr; decimal".
   *
   * <p>"~ x" returns the negation of {@code x}.
   */
  DECIMAL_OP_NEGATE(
      "Decimal",
      "~",
      ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL))),

  /**
   * Operator "Decimal.+", of type "decimal * decimal &rarr; decimal".
   *
   * <p>"x + y" returns the sum of {@code x} and {@code y}. Raises {@code
   * Overflow} if the result is too large.
   */
  DECIMAL_OP_PLUS(
      "Decimal",
      "+",
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              ts.lookup(Eqtype.DECIMAL))),

  /**
   * Operator "Decimal.*", of type "decimal * decimal &rarr; decimal".
   *
   * <p>"x * y" returns the product of {@code x} and {@code y}. Raises {@code
   * Overflow} if the result is too large.
   */
  DECIMAL_OP_TIMES(
      "Decimal",
      "*",
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              ts.lookup(Eqtype.DECIMAL))),

  /**
   * Constant "Decimal.precision", of type "int".
   *
   * <p>The number of digits in the significand, 34.
   */
  DECIMAL_PRECISION("Decimal", "precision", ts -> INT),

  /**
   * Constant "Decimal.radix", of type "int".
   *
   * <p>The base of the representation, 10.
   */
  DECIMAL_RADIX("Decimal", "radix", ts -> INT),

  /**
   * Function "Decimal.realCeil", of type "decimal &rarr; decimal".
   *
   * <p>Returns the smallest integer-valued decimal not less than {@code d}.
   */
  DECIMAL_REAL_CEIL(
      "Decimal",
      "realCeil",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL))),

  /**
   * Function "Decimal.realFloor", of type "decimal &rarr; decimal".
   *
   * <p>Returns the largest integer-valued decimal not larger than {@code d}.
   */
  DECIMAL_REAL_FLOOR(
      "Decimal",
      "realFloor",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL))),

  /**
   * Function "Decimal.realRound", of type "decimal &rarr; decimal".
   *
   * <p>Returns the integer-valued decimal nearest to {@code d}. In the case of
   * a tie, returns the even one.
   */
  DECIMAL_REAL_ROUND(
      "Decimal",
      "realRound",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL))),

  /**
   * Function "Decimal.realTrunc", of type "decimal &rarr; decimal".
   *
   * <p>Returns {@code d} rounded toward zero to an integer-valued decimal.
   */
  DECIMAL_REAL_TRUNC(
      "Decimal",
      "realTrunc",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL))),

  /**
   * Function "Decimal.rem", of type "decimal * decimal &rarr; decimal".
   *
   * <p>"rem (x, y)" returns the remainder {@code x - n * y}, where {@code n} is
   * the quotient {@code x / y} truncated toward zero. The result has the same
   * sign as {@code x}. Raises {@code Div} if {@code y} is zero.
   */
  DECIMAL_REM(
      "Decimal",
      "rem",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              ts.lookup(Eqtype.DECIMAL))),

  /**
   * Function "Decimal.round", of type "decimal &rarr; int".
   *
   * <p>Returns the {@code int} nearest to {@code d}. In the case of a tie,
   * returns the even one. Raises {@code Overflow} if the result is not
   * representable as an {@code int}.
   */
  DECIMAL_ROUND(
      "Decimal",
      "round",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), INT)),

  /**
   * Function "Decimal.sign", of type "decimal &rarr; int".
   *
   * <p>Returns ~1, 0, or 1, according to whether {@code d} is negative, zero,
   * or positive.
   */
  DECIMAL_SIGN(
      "Decimal", "sign", true, ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), INT)),

  /**
   * Function "Decimal.toReal", of type "decimal &rarr; real".
   *
   * <p>Converts {@code d} to the nearest real.
   */
  DECIMAL_TO_REAL(
      "Decimal",
      "toReal",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), REAL)),

  /**
   * Function "Decimal.toString", of type "decimal &rarr; string".
   *
   * <p>Converts {@code d} to a string, using plain notation if the adjusted
   * exponent is at least ~7 and less than 34, otherwise scientific notation.
   */
  DECIMAL_TO_STRING(
      "Decimal",
      "toString",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), STRING)),

  /**
   * Function "Decimal.trunc", of type "decimal &rarr; int".
   *
   * <p>Returns {@code d} rounded toward zero to an {@code int}. Raises {@code
   * Overflow} if the result is not representable as an {@code int}.
   */
  DECIMAL_TRUNC(
      "Decimal",
      "trunc",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.DECIMAL), INT)),

  /**
   * Function "Either.app", of type "(&alpha; &rarr; unit) * (&beta; &rarr;
   * unit) * (&alpha;, &beta;) either &rarr; unit".
   */
  EITHER_APP(
      "Either",
      "app",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.tupleType(
                          ts.fnType(h.get(0), UNIT), ts.fnType(h.get(1), UNIT)),
                      h.either(0, 1),
                      UNIT))),

  /**
   * Function "Either.appLeft", of type "(&alpha; &rarr; unit) * (&alpha;,
   * &beta;) either &rarr; unit".
   */
  EITHER_APP_LEFT(
      "Either",
      "appLeft",
      ts ->
          ts.forallType(
              2,
              h -> ts.fnType(ts.fnType(h.get(0), UNIT), h.either(0, 1), UNIT))),

  /**
   * Function "Either.appRight", of type "(&beta; &rarr; unit) * (&alpha;,
   * &beta;) either &rarr; unit".
   */
  EITHER_APP_RIGHT(
      "Either",
      "appRight",
      ts ->
          ts.forallType(
              2,
              h -> ts.fnType(ts.fnType(h.get(1), UNIT), h.either(0, 1), UNIT))),

  /**
   * Function "Either.asLeft", of type "(&alpha;, &beta;) either &rarr; &alpha;
   * option".
   */
  EITHER_AS_LEFT(
      "Either",
      "asLeft",
      true,
      ts -> ts.forallType(2, h -> ts.fnType(h.either(0, 1), h.option(0)))),

  /**
   * Function "Either.asRight", of type "(&alpha;, &beta;) either &rarr; &beta;
   * option".
   */
  EITHER_AS_RIGHT(
      "Either",
      "asRight",
      true,
      ts -> ts.forallType(2, h -> ts.fnType(h.either(0, 1), h.option(1)))),

  /**
   * Function "Either.fold", of type "(&alpha; * &beta; &rarr; &alpha;) *
   * (&gamma; * &beta; &rarr; &beta;) * &beta; (&alpha;, &gamma;) either &rarr;
   * &beta;".
   */
  EITHER_FOLD(
      "Either",
      "fold",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.tupleType(
                          ts.fnType(ts.tupleType(h.get(0), h.get(1)), h.get(1)),
                          ts.fnType(
                              ts.tupleType(h.get(2), h.get(1)), h.get(1))),
                      h.get(1),
                      h.either(0, 2),
                      h.get(1)))),

  /**
   * Function "Either.isLeft", of type "(&alpha;, &beta;) either &rarr; bool".
   */
  EITHER_IS_LEFT(
      "Either",
      "isLeft",
      true,
      ts -> ts.forallType(2, h -> ts.fnType(h.either(0, 1), BOOL))),

  /**
   * Function "Either.isRight", of type "(&alpha;, &beta;) either &rarr; bool".
   */
  EITHER_IS_RIGHT(
      "Either",
      "isRight",
      true,
      ts -> ts.forallType(2, h -> ts.fnType(h.either(0, 1), BOOL))),

  /**
   * Function "Either.map", of type "(&alpha; &rarr; &gamma;) * (&beta; &rarr;
   * &delta;) * (&alpha;, &beta;) either &rarr; (&gamma;, &delta;) either".
   */
  EITHER_MAP(
      "Either",
      "map",
      ts ->
          ts.forallType(
              4,
              h ->
                  ts.fnType(
                      ts.tupleType(
                          ts.fnType(h.get(0), h.get(2)),
                          ts.fnType(h.get(1), h.get(3))),
                      h.either(0, 1),
                      h.either(2, 3)))),

  /**
   * Function "Either.mapLeft", of type "(&alpha; &rarr; &beta;) &rarr;
   * (&alpha;, &gamma;) either &rarr; (&beta;, &gamma;) either".
   */
  EITHER_MAP_LEFT(
      "Either",
      "mapLeft",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), h.get(1)),
                      h.either(0, 2),
                      h.either(1, 2)))),

  /**
   * Function "Either.mapRight", of type "(&alpha; &rarr; &beta;) &rarr;
   * (&gamma;, &alpha;) either &rarr; (&gamma;, &beta;) either".
   */
  EITHER_MAP_RIGHT(
      "Either",
      "mapRight",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(1), h.get(2)),
                      h.either(0, 1),
                      h.either(0, 2)))),

  /**
   * Function "Either.partition", of type "(&alpha;, &beta;) either list &rarr;
   * &alpha; list * &beta; list".
   */
  EITHER_PARTITION(
      "Either",
      "partition",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.listType(h.either(0, 1)),
                      ts.tupleType(
                          ts.listType(h.get(0)), ts.listType(h.get(1)))))),

  /**
   * Function "Either.proj", of type "(&alpha;, &alpha;) either &rarr; &alpha;".
   */
  EITHER_PROJ(
      "Either",
      "proj",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.either(0, 0), h.get(0)))),

  /**
   * Function "Fn.apply", of type "(&alpha; &rarr; &beta;) * &alpha; &rarr;
   * &beta;".
   */
  FN_APPLY(
      "Fn",
      "apply",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.tupleType(ts.fnType(h.get(0), h.get(1)), h.get(0)),
                      h.get(1)))),

  /** Function "Fn.const", of type "&alpha; &rarr; &beta; &rarr; &alpha;". */
  FN_CONST(
      "Fn",
      "const",
      ts -> ts.forallType(2, h -> ts.fnType(h.get(0), h.get(1), h.get(0)))),

  /**
   * Function "Fn.curry" of type "(&alpha; * &beta; &rarr; &gamma;) * &alpha; *
   * &beta; &rarr; &gamma;".
   */
  FN_CURRY(
      "Fn",
      "curry",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), h.get(2)),
                      h.get(0),
                      h.get(1),
                      h.get(2)))),

  /** Function "Fn.equal", of type "&alpha; &rarr; &alpha; &rarr; bool". */
  FN_EQUAL(
      "Fn",
      "equal",
      ts -> ts.forallType(1, h -> ts.fnType(h.get(0), h.get(0), BOOL))),

  /**
   * Function "Fn.flip" of type "(&alpha; * &beta; &rarr; &gamma;) * &beta; *
   * &alpha; &rarr; &gamma;".
   */
  FN_FLIP(
      "Fn",
      "flip",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), h.get(2)),
                      ts.fnType(ts.tupleType(h.get(1), h.get(0)), h.get(2))))),

  /** Function "Fn.id", of type "&alpha; &rarr; &alpha;". */
  FN_ID("Fn", "id", ts -> ts.forallType(1, h -> ts.fnType(h.get(0), h.get(0)))),

  /** Function "Fn.notEqual", of type "&alpha; &rarr; &alpha; &rarr; bool". */
  FN_NOT_EQUAL(
      "Fn",
      "notEqual",
      ts -> ts.forallType(1, h -> ts.fnType(h.get(0), h.get(0), BOOL))),

  /**
   * Operator "Fn.o", of type "(&beta; &rarr; &gamma;) * (&alpha; &rarr; &beta;)
   * &rarr; &alpha; &rarr; &gamma;".
   *
   * @see #GENERAL_O
   */
  FN_O(
      "Fn",
      "o",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.tupleType(
                          ts.fnType(h.get(1), h.get(2)),
                          ts.fnType(h.get(0), h.get(1))),
                      ts.fnType(h.get(0), h.get(2))))),

  /**
   * Function "Fn.repeat" of type "int * (&alpha; &rarr; &alpha;) * &alpha;
   * &rarr; &alpha;".
   */
  FN_REPEAT(
      "Fn",
      "repeat",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      INT,
                      ts.fnType(h.get(0), h.get(0)),
                      ts.fnType(h.get(0), h.get(0))))),

  /**
   * Function "Fn.uncurry" of type "(&alpha; * &beta; &rarr; &gamma;) * &alpha;
   * &rarr; &beta; &rarr; &gamma;".
   */
  FN_UNCURRY(
      "Fn",
      "uncurry",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), h.get(1), h.get(2)),
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), h.get(2))))),

  /**
   * Function "General.before" of type "&alpha; * unit &rarr; &alpha;".
   *
   * <p>Evaluates to the first argument, ignoring the second.
   */
  GENERAL_BEFORE(
      "General",
      "before",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), UNIT), h.get(0)))),

  /**
   * Function "General.exnMessage" of type "exn &rarr; string".
   *
   * <p>Returns a message associated with an exception.
   */
  GENERAL_EXN_MESSAGE(
      "General", "exnMessage", ts -> ts.fnType(ts.lookup("exn"), STRING)),

  /**
   * Function "General.exnName" of type "exn &rarr; string".
   *
   * <p>Returns the name of an exception.
   */
  GENERAL_EXN_NAME(
      "General", "exnName", ts -> ts.fnType(ts.lookup("exn"), STRING)),

  /** Function "General.ignore", of type "&alpha; &rarr; unit". */
  GENERAL_IGNORE(
      "General",
      "ignore",
      ts -> ts.forallType(1, h -> ts.fnType(h.get(0), UNIT))),

  /**
   * Function "General.o", and operator "op o", of type "(&beta; &rarr; &gamma;)
   * * (&alpha; &rarr; &beta;) &rarr; &alpha; &rarr; &gamma;"
   *
   * <p>"f o g" is the function composition of "f" and "g". Thus, "(f o g) a" is
   * equivalent to "f (g a)".
   */
  GENERAL_O(
      "General",
      "o",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.tupleType(
                          ts.fnType(h.get(1), h.get(2)),
                          ts.fnType(h.get(0), h.get(1))),
                      ts.fnType(h.get(0), h.get(2))))),

  /* TODO:
  val ~ : int -> int
  val * : int * int -> int
  val div : int * int -> int
  val mod : int * int -> int
  val quot : int * int -> int
  val rem : int * int -> int
  val + : int * int -> int
  val - : int * int -> int
  val > : int * int -> bool
  val >= : int * int -> bool
  val < : int * int -> bool
  val <= : int * int -> bool
   */

  /** Function "Int.abs" of type "int &rarr; int". */
  INT_ABS("Int", "abs", true, ts -> ts.fnType(INT, INT)),

  /** Function "Int.compare", of type "int * int &rarr; order". */
  INT_COMPARE(
      "Int",
      "compare",
      true,
      ts -> ts.fnType(ts.tupleType(INT, INT), ts.order())),

  /** Function "Int.div", of type "int * int &rarr; int". */
  INT_DIV("Int", "div", ts -> ts.fnType(ts.tupleType(INT, INT), INT)),

  /**
   * Function "Int.fmt", of type "StringCvt.radix &rarr; int &rarr; string".
   *
   * <p>{@code fmt radix i} converts {@code i} to a string. The hexadecimal
   * digits 10 through 15 are represented as {@code A} through {@code F}, and a
   * negative number is prefixed with a tilde {@code ~}.
   */
  INT_FMT(
      "Int",
      "fmt",
      ts ->
          ts.fnType(
              ts.lookup(Datatype.STRING_CVT_RADIX), ts.fnType(INT, STRING))),

  /** Function "Int.fromInt", of type "int &rarr; int". */
  INT_FROM_INT("Int", "fromInt", ts -> ts.fnType(INT, INT)),

  /** Function "Int.fromLarge", of type "int &rarr; int". */
  INT_FROM_LARGE("Int", "fromLarge", ts -> ts.fnType(INT, INT)),

  /**
   * Function "Int.fromString s", of type "string &rarr; int option", scans a
   * {@code int} value from a {@code string}. Returns {@code SOME(r)} if a
   * {@code int} value can be scanned from a prefix of {@code s}, ignoring any
   * initial whitespace; otherwise, it returns {@code NONE}. This function is
   * equivalent to {@code StringCvt.scanString scan}.
   */
  INT_FROM_STRING("Int", "fromString", ts -> ts.fnType(STRING, ts.option(INT))),

  /**
   * Function "Int.max", of type "int * int &rarr; int".
   *
   * <p>Returns the larger of the arguments. If exactly one argument is NaN,
   * returns the other argument. If both arguments are NaN, returns NaN.
   */
  INT_MAX("Int", "max", true, ts -> ts.fnType(ts.tupleType(INT, INT), INT)),

  /** Constant "Int.maxInt", of type "int option". */
  INT_MAX_INT("Int", "maxInt", ts -> ts.option(INT)),

  /**
   * Function "Int.min", of type "int * int &rarr; int".
   *
   * <p>Returns the smaller of the arguments. If exactly one argument is NaN,
   * returns the other argument. If both arguments are NaN, returns NaN.
   */
  INT_MIN("Int", "min", true, ts -> ts.fnType(ts.tupleType(INT, INT), INT)),

  /** Constant "Int.minInt", of type "int option". */
  INT_MIN_INT("Int", "minInt", ts -> ts.option(INT)),

  /**
   * Function "Int.mod", of type "int * int &rarr; int".
   *
   * <p>Returns the fractional part of r. "intMod" is equivalent to "#frac o
   * split".
   */
  INT_MOD("Int", "mod", ts -> ts.fnType(ts.tupleType(INT, INT), INT)),

  /**
   * Operator "Int.&gt;=", of type "int * int &rarr; bool".
   *
   * <p>"i &ge; j" returns true if {@code i} is greater than or equal to {@code
   * j}.
   */
  INT_OP_GE("Int", ">=", ts -> ts.fnType(ts.tupleType(INT, INT), BOOL)),

  /**
   * Operator "Int.&gt;", of type "int * int &rarr; bool".
   *
   * <p>"i &gt; j" returns true if {@code i} is greater than {@code j}.
   */
  INT_OP_GT("Int", ">", ts -> ts.fnType(ts.tupleType(INT, INT), BOOL)),

  /**
   * Operator "Int.&lt;=", of type "int * int &rarr; bool".
   *
   * <p>"i &le; j" returns true if {@code i} is less than or equal to {@code j}.
   */
  INT_OP_LE("Int", "<=", ts -> ts.fnType(ts.tupleType(INT, INT), BOOL)),

  /**
   * Operator "Int.&lt;", of type "int * int &rarr; bool".
   *
   * <p>"i &lt; j" returns true if {@code i} is less than {@code j}.
   */
  INT_OP_LT("Int", "<", ts -> ts.fnType(ts.tupleType(INT, INT), BOOL)),

  /**
   * Operator "Int.-", of type "int * int &rarr; int".
   *
   * <p>"i - j" returns the difference of {@code i} and {@code j}.
   */
  INT_OP_MINUS("Int", "-", ts -> ts.fnType(ts.tupleType(INT, INT), INT)),

  /**
   * Operator "Int.~", of type "int &rarr; int".
   *
   * <p>"~ i" returns the negation of {@code i}.
   */
  INT_OP_NEGATE("Int", "~", ts -> ts.fnType(INT, INT)),

  /**
   * Operator "Int.+", of type "int * int &rarr; int".
   *
   * <p>"i + j" returns the sum of {@code i} and {@code j}.
   */
  INT_OP_PLUS("Int", "+", ts -> ts.fnType(ts.tupleType(INT, INT), INT)),

  /**
   * Operator "Int.*", of type "int * int &rarr; int".
   *
   * <p>"i * j" returns the product of {@code i} and {@code j}.
   */
  INT_OP_TIMES("Int", "*", ts -> ts.fnType(ts.tupleType(INT, INT), INT)),

  /** Constant "Int.precision", of type "int option". */
  INT_PRECISION("Int", "precision", ts -> ts.option(INT)),

  /** Function "Int.quot", of type "int * int &rarr; int". */
  INT_QUOT("Int", "quot", true, ts -> ts.fnType(ts.tupleType(INT, INT), INT)),

  /**
   * Function "Int.rem", of type "int * int &rarr; int".
   *
   * <p>Returns the remainder {@code x - n * y}, where {@code n = trunc (x /
   * y)}. The result has the same sign as {@code x} and has absolute value less
   * than the absolute value of {@code y}. If {@code x} is an infinity or {@code
   * y} is 0, returns NaN. If {@code y} is an infinity, returns {@code x}.
   */
  INT_REM("Int", "rem", true, ts -> ts.fnType(ts.tupleType(INT, INT), INT)),

  /**
   * Function "Int.sameSign", of type "int * int &rarr; bool".
   *
   * <p>Returns true if and only if {@code signBit r1} equals {@code signBit
   * r2}.
   */
  INT_SAME_SIGN(
      "Int", "sameSign", true, ts -> ts.fnType(ts.tupleType(INT, INT), BOOL)),

  /**
   * Function "Int.scan", of type "radix &rarr; (char, &alpha;) reader &rarr;
   * (int, &alpha;) reader".
   *
   * <p>"scan radix getc strm" returns "SOME (i, rest)" if an integer in the
   * format denoted by "radix" can be read from a prefix of "strm", after
   * skipping initial whitespace; "NONE" otherwise. Raises "Overflow" if an
   * integer can be read but is too large for type "int".
   */
  INT_SCAN(
      "Int",
      "scan",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.lookup(Datatype.STRING_CVT_RADIX),
                      ts.reader(CHAR, h.get(0)),
                      ts.reader(INT, h.get(0))))),

  /**
   * Function "Int.sign", of type "int &rarr; int".
   *
   * <p>Returns ~1 if r is negative, 0 if r is zero, or 1 if r is positive. An
   * infinity returns its sign; a zero returns 0 regardless of its sign. It
   * raises {@link BuiltInExn#DOMAIN Domain} on NaN.
   */
  INT_SIGN("Int", "sign", true, ts -> ts.fnType(INT, INT)),

  /** Function "Int.toInt", of type "int &rarr; int". */
  INT_TO_INT("Int", "toInt", ts -> ts.fnType(INT, INT)),

  /** Function "Int.toLarge", of type "int &rarr; int". */
  INT_TO_LARGE("Int", "toLarge", ts -> ts.fnType(INT, INT)),

  /**
   * Function "Int.toString", of type "int &rarr; string".
   *
   * <p>"toString r" converts ints into strings. The value returned by {@code
   * toString t} is equivalent to:
   *
   * <pre>{@code
   * (fmt (StringCvt.GEN NONE) r)
   * }</pre>
   */
  INT_TO_STRING("Int", "toString", true, ts -> ts.fnType(INT, STRING)),

  /**
   * Function "Interact.use" of type "string &rarr; unit"
   *
   * <p>"use f" loads source text from the file named `f`.
   */
  INTERACT_USE("Interact", "use", ts -> ts.fnType(STRING, UNIT)),

  /**
   * Function "Interact.useSilently" of type "string &rarr; unit"
   *
   * <p>"useSilently f" loads source text from the file named `f`, without
   * printing to stdout.
   */
  INTERACT_USE_SILENTLY(
      "Interact", "useSilently", ts -> ts.fnType(STRING, UNIT)),

  /**
   * Function "List.all", of type "(&alpha; &rarr; bool) &rarr; &alpha; list
   * &rarr; bool".
   *
   * <p>"all f l" applies f to each element x of the list l, from left to right,
   * until {@code f x} evaluates to false; it returns false if such an x exists
   * and true otherwise. It is equivalent to not(exists (not o f) l)).
   */
  LIST_ALL(
      "List",
      "all",
      ts -> ts.forallType(1, h -> ts.fnType(h.predicate(0), h.list(0), BOOL))),

  /**
   * Function "List.app", of type "(&alpha; &rarr; unit) &rarr; &alpha; list
   * &rarr; unit".
   *
   * <p>"app f l" applies f to the elements of l, from left to right.
   */
  LIST_APP(
      "List",
      "app",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.fnType(h.get(0), UNIT), h.list(0), UNIT))),

  /**
   * Function "List.@", and operator "@", of type "&alpha; list * &alpha; list
   * &rarr; &alpha; list".
   *
   * <p>"l1 @ l2" returns the list that is the concatenation of l1 and l2.
   */
  LIST_AT(
      "List",
      "@",
      ts ->
          ts.forallType(
              1,
              h -> ts.fnType(ts.tupleType(h.list(0), h.list(0)), h.list(0)))),

  /**
   * Function "List.collate", of type "(&alpha; * &alpha; &rarr; order) &rarr;
   * &alpha; list * &alpha; list &rarr; order".
   *
   * <p>"collate f (l1, l2)" performs lexicographic comparison of the two lists
   * using the given ordering f on the list elements.
   */
  LIST_COLLATE(
      "List",
      "collate",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(0)), ts.order()),
                      ts.tupleType(h.list(0), h.list(0)),
                      ts.order()))),

  /**
   * Function "List.concat", of type "&alpha; list list &rarr; &alpha; list".
   *
   * <p>"concat l" returns the list that is the concatenation of all the lists
   * in l in order. {@code concat[l1,l2,...ln] = l1 @ l2 @ ... @ ln}
   */
  LIST_CONCAT(
      "List",
      "concat",
      ts ->
          ts.forallType(1, h -> ts.fnType(ts.listType(h.list(0)), h.list(0)))),

  /**
   * Function "List.drop", of type "&alpha; list * int &rarr; &alpha; list".
   *
   * <p>"drop (l, i)" returns what is left after dropping the first i elements
   * of the list l.
   *
   * <p>It raises {@link BuiltInExn#SUBSCRIPT Subscript} if i &lt; 0 or i &gt;
   * length l.
   *
   * <p>It holds that {@code take(l, i) @ drop(l, i) = l} when 0 &le; i &le;
   * length l.
   *
   * <p>We also have {@code drop(l, length l) = []}.
   */
  LIST_DROP(
      "List",
      "drop",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.list(0), INT), h.list(0)))),

  /**
   * Function "List.except", of type "&alpha; list list &rarr; &alpha; list".
   *
   * <p>"except l" returns the list that is the first list in {@code l} minus
   * the second and all subsequent lists. It raises {@link BuiltInExn#EMPTY
   * Empty} if {@code l} is empty.
   */
  LIST_EXCEPT(
      "List",
      "except",
      ts ->
          ts.forallType(1, h -> ts.fnType(ts.listType(h.list(0)), h.list(0)))),

  /**
   * Function "List.exists", of type "(&alpha; &rarr; bool) &rarr; &alpha; list
   * &rarr; bool".
   *
   * <p>"exists f l" applies f to each element x of the list l, from left to
   * right, until {@code f x} evaluates to true; it returns true if such an x
   * exists and false otherwise.
   */
  LIST_EXISTS(
      "List",
      "exists",
      ts -> ts.forallType(1, h -> ts.fnType(h.predicate(0), h.list(0), BOOL))),

  /**
   * Function "List.filter", of type "(&alpha; &rarr; bool) &rarr; &alpha; list
   * &rarr; &alpha; list".
   *
   * <p>"filter f l" applies f to each element x of l, from left to right, and
   * returns the list of those x for which {@code f x} evaluated to true, in the
   * same order as they occurred in the argument list.
   */
  LIST_FILTER(
      "List",
      "filter",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(h.predicate(0), h.list(0), h.list(0)))),

  /**
   * Function "List.find", of type "(&alpha; &rarr; bool) &rarr; &alpha; list
   * &rarr; &alpha; option".
   *
   * <p>"find f l" applies f to each element x of the list l, from left to
   * right, until {@code f x} evaluates to true. It returns SOME(x) if such an x
   * exists; otherwise it returns NONE.
   */
  LIST_FIND(
      "List",
      "find",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(h.predicate(0), h.list(0), h.option(0)))),

  /**
   * Function "List.foldl", of type "(&alpha; * &beta; &rarr; &beta;) &rarr;
   * &beta; &rarr; &alpha; list &rarr; &beta;".
   *
   * <p>"foldl f init [x1, x2, ..., xn]" returns {@code f(xn,...,f(x2, f(x1,
   * init))...)} or {@code init} if the list is empty.
   */
  LIST_FOLDL(
      "List",
      "foldl",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), h.get(1)),
                      h.get(1),
                      h.list(0),
                      h.get(1)))),

  /**
   * Function "List.foldr", of type "(&alpha; * &beta; &rarr; &beta;) &rarr;
   * &beta; &rarr; &alpha; list &rarr; &beta;".
   *
   * <p>"foldr f init [x1, x2, ..., xn]" returns {@code f(x1, f(x2, ..., f(xn,
   * init)...))} or {@code init} if the list is empty.
   */
  LIST_FOLDR(
      "List",
      "foldr",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), h.get(1)),
                      h.get(1),
                      h.list(0),
                      h.get(1)))),

  /**
   * Function "List.getItem", of type "&alpha; list &rarr; (&alpha; * &alpha;
   * list) option".
   *
   * <p>"getItem l" returns {@code NONE} if the list is empty, and {@code
   * SOME(hd l,tl l)} otherwise. This function is particularly useful for
   * creating value readers from lists of characters. For example, {@code
   * Int.scan StringCvt.DEC getItem} has the type {@code (int, char list)
   * StringCvt.reader} and can be used to scan decimal integers from lists of
   * characters.
   */
  LIST_GET_ITEM(
      "List",
      "getItem",
      true,
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      h.list(0),
                      ts.option(ts.tupleType(h.get(0), h.list(0)))))),

  /**
   * Function "List.hd", of type "&alpha; list &rarr; &alpha;".
   *
   * <p>"hd l" returns the first element of l. It raises {@link BuiltInExn#EMPTY
   * Empty} if l is nil.
   */
  LIST_HD(
      "List",
      "hd",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.list(0), h.get(0)))),

  /**
   * Function "List.intersect", of type "&alpha; list list &rarr; &alpha; list".
   *
   * <p>"intersect l" returns the list that is the intersection of all lists in
   * l. It raises {@link BuiltInExn#EMPTY Empty} if {@code l} is empty.
   */
  LIST_INTERSECT(
      "List",
      "intersect",
      ts ->
          ts.forallType(1, h -> ts.fnType(ts.listType(h.list(0)), h.list(0)))),

  /**
   * Function "List.last", of type "&alpha; list &rarr; &alpha;".
   *
   * <p>"last l" returns the last element of l. It raises {@link
   * BuiltInExn#EMPTY Empty} if l is nil.
   */
  LIST_LAST(
      "List",
      "last",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.list(0), h.get(0)))),

  /**
   * Function "List.length", of type "&alpha; list &rarr; int".
   *
   * <p>"length l" returns the number of elements in the list l.
   */
  LIST_LENGTH(
      "List",
      "length",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.list(0), INT))),

  /**
   * Function "List.map", of type "(&alpha; &rarr; &beta;) &rarr; &alpha; list
   * &rarr; &beta; list".
   *
   * <p>"map f l" applies f to each element of l from left to right, returning
   * the list of results.
   */
  LIST_MAP(
      "List",
      "map",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), h.get(1)), h.list(0), h.list(1)))),

  /**
   * Function "List.mapPartial", of type "(&alpha; &rarr; &beta; option) &rarr;
   * &alpha; list &rarr; &beta; list".
   *
   * <p>"mapPartial f l" applies f to each element of l from left to right,
   * returning a list of results, with SOME stripped, where f was defined. f is
   * not defined for an element of l if f applied to the element returns NONE.
   * The above expression is equivalent to: {@code ((map valOf) o (filter
   * isSome) o (map f)) l}
   */
  LIST_MAP_PARTIAL(
      "List",
      "mapPartial",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), h.option(1)), h.list(0), h.list(1)))),

  /**
   * Function "List.mapi", of type "(int * &alpha; &rarr; &beta;) &rarr; &alpha;
   * list &rarr; &beta; list".
   *
   * <p>"mapi f l" applies f to each element of l from left to right, returning
   * the list of results.
   */
  LIST_MAPI(
      "List",
      "mapi",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(INT, h.get(0)), h.get(1)),
                      h.list(0),
                      h.list(1)))),

  /**
   * Constant "List.nil", of type "&alpha; list".
   *
   * <p>"nil" is the empty list.
   */
  LIST_NIL("List", "nil", ts -> ts.forallType(1, h -> h.list(0))),

  /**
   * Function "List.nth", of type "&alpha; list * int &rarr; &alpha;".
   *
   * <p>"nth (l, i)" returns the {@code i}<sup>th</sup> element of the list
   * {@code l}, counting from 0. It raises {@link BuiltInExn#SUBSCRIPT
   * Subscript} if {@code i < 0} or {@code i >= length l}. We have {@code
   * nth(l,0) = hd l}, ignoring exceptions.
   */
  LIST_NTH(
      "List",
      "nth",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.list(0), INT), h.get(0)))),

  /**
   * Function "List.null", of type "&alpha; list &rarr; bool".
   *
   * <p>"null l" returns true if the list l is empty.
   */
  LIST_NULL(
      "List",
      "null",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.list(0), BOOL))),

  /**
   * Function "List.only", of type "&alpha; list &rarr; &alpha;".
   *
   * <p>"only l" returns the only element of list {@code l}. It raises {@link
   * net.hydromatic.morel.eval.BuiltInExn#EMPTY Empty} if {@code l} is empty,
   * {@link net.hydromatic.morel.eval.BuiltInExn#SIZE Size} if {@code l} has
   * more than one element.
   */
  LIST_ONLY(
      "List",
      "only",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.list(0), h.get(0)))),

  /**
   * Function "ListPair.all", of type "(&alpha; * &beta; &rarr; bool) &rarr;
   * &alpha; list * &beta; list &rarr; bool".
   *
   * <p>"all f (l1, l2)" provides short-circuit testing of a predicate over a
   * pair of lists.
   *
   * <p>It is equivalent to:
   *
   * <pre>{@code List.all f (zip (l1, l2))}</pre>
   */
  LIST_PAIR_ALL(
      "ListPair",
      "all",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), BOOL),
                      ts.tupleType(h.list(0), h.list(1)),
                      BOOL))),

  /**
   * Function "ListPair.allEq", of type "(&alpha; * &beta; &rarr; bool) &rarr;
   * &alpha; list * &beta; list &rarr; bool"
   *
   * <p>"allEq f (l1, l2)" returns true if {@code l1} and {@code l2} have equal
   * length and all pairs of elements satisfy the predicate {@code f}. That is,
   * the expression is equivalent to:
   *
   * <pre>{@code
   * (List.length l1 = List.length l2) andalso
   * (List.all f (zip (l1, l2)))
   * }</pre>
   */
  LIST_PAIR_ALL_EQ(
      "ListPair",
      "allEq",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), BOOL),
                      ts.tupleType(h.list(0), h.list(1)),
                      BOOL))),

  /**
   * Function "ListPair.app", of type "(&alpha; * &beta; &rarr; unit) &rarr;
   * &alpha; list * &beta; list &rarr; unit".
   *
   * <p>"app f (xs, ys)" applies the function {@code f} to the list of pairs of
   * elements generated from left to right from the lists {@code l1} and {@code
   * l2}. If the lists are of unequal lengths, ignores the excess elements from
   * the tail of the longer one. It is equivalent to:
   *
   * <pre>{@code List.app f (zip (l1, l2))}</pre>
   *
   * <p>ignoring possible side effects of the function {@code f}.
   */
  LIST_PAIR_APP(
      "ListPair",
      "app",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), UNIT),
                      ts.tupleType(h.list(0), h.list(1)),
                      UNIT))),

  /**
   * Function "ListPair.appEq", of type "(&alpha; * &beta; &rarr; unit) &rarr;
   * &alpha; list * &beta; list &rarr; unit".
   *
   * <p>"appEq f (xs, ys)" applies the function {@code f} to the list of pairs
   * of elements generated from left to right from the lists {@code l1} and
   * {@code l2}. If the lists are of unequal lengths, raises {@link
   * BuiltInExn#UNEQUAL_LENGTHS UnequalLengths}. It is equivalent to:
   *
   * <pre>{@code List.app f (zipEq (l1, l2))}</pre>
   *
   * <p>ignoring possible side effects of the function {@code f}.
   */
  LIST_PAIR_APP_EQ(
      "ListPair",
      "appEq",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), UNIT),
                      ts.tupleType(h.list(0), h.list(1)),
                      UNIT))),

  /**
   * Function "ListPair.exists", of type "(&alpha; * &beta; &rarr; bool) &rarr;
   * &alpha; list * &beta; list &rarr; bool".
   *
   * <p>"exists f (l1, l2)" provides short-circuit testing of a predicate over a
   * pair of lists.
   *
   * <p>It is equivalent to:
   *
   * <pre>{@code List.exists f (zip (l1, l2))}</pre>
   */
  LIST_PAIR_EXISTS(
      "ListPair",
      "exists",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), BOOL),
                      ts.tupleType(h.list(0), h.list(1)),
                      BOOL))),

  /**
   * Function "ListPair.foldl", of type "(&alpha; * &beta; * &gamma; &rarr;
   * &gamma;) &rarr; &gamma; &rarr; &alpha; list * &beta; list &rarr; &gamma;".
   *
   * <p>"foldl f init (l1, l2)" returns the result of folding the function
   * {@code f} in the specified direction over the pair of lists {@code l1} and
   * {@code l2} starting with the value {@code init}. It is equivalent to:
   *
   * <pre>{@code List.foldl f' init (zip (l1, l2))}</pre>
   *
   * <p>where {@code f'} is {@code fn ((a,b),c) => f(a,b,c)} and ignoring
   * possible side effects of the function {@code f}.
   */
  LIST_PAIR_FOLDL(
      "ListPair",
      "foldl",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.fnType(
                          ts.tupleType(h.get(0), h.get(1), h.get(2)), h.get(2)),
                      h.get(2),
                      ts.tupleType(h.list(0), h.list(1)),
                      h.get(2)))),

  /**
   * Function "ListPair.foldlEq", of type "(&alpha; * &beta; * &gamma; &rarr;
   * &gamma;) &rarr; &gamma; &rarr; &alpha; list * &beta; list &rarr; &gamma;".
   *
   * <p>"foldl fEq init (l1, l2)" returns the result of folding the function
   * {@code f} in the specified direction over the pair of lists {@code l1} and
   * {@code l2} starting with the value {@code init}. It is equivalent to:
   *
   * <pre>{@code List.foldl f' init (zipEq (l1, l2))}</pre>
   *
   * <p>where {@code f'} is {@code fn ((a,b),c) => f(a,b,c)} and ignoring
   * possible side effects of the function {@code f}.
   */
  LIST_PAIR_FOLDL_EQ(
      "ListPair",
      "foldlEq",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.fnType(
                          ts.tupleType(h.get(0), h.get(1), h.get(2)), h.get(2)),
                      h.get(2),
                      ts.tupleType(h.list(0), h.list(1)),
                      h.get(2)))),

  /**
   * Function "ListPair.foldr", of type "(&alpha; * &beta; * &gamma; &rarr;
   * &gamma;) &rarr; &gamma; &rarr; &alpha; list * &beta; list &rarr; &gamma;".
   *
   * <p>"foldr f init (l1, l2)" returns the result of folding the function
   * {@code f} in the specified direction over the pair of lists {@code l1} and
   * {@code l2} starting with the value {@code init}. It is equivalent to:
   *
   * <pre>{@code List.foldr f' init (zip (l1, l2))}</pre>
   *
   * <p>where {@code f'} is {@code fn ((a,b),c) => f(a,b,c)} and ignoring
   * possible side effects of the function {@code f}.
   */
  LIST_PAIR_FOLDR(
      "ListPair",
      "foldr",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.fnType(
                          ts.tupleType(h.get(0), h.get(1), h.get(2)), h.get(2)),
                      h.get(2),
                      ts.tupleType(h.list(0), h.list(1)),
                      h.get(2)))),

  /**
   * Function "ListPair.foldrEq", of type "(&alpha; * &beta; * &gamma; &rarr;
   * &gamma;) &rarr; &gamma; &rarr; &alpha; list * &beta; list &rarr; &gamma;".
   *
   * <p>"foldrEq f init (l1, l2)" returns the result of folding the function
   * {@code f} in the specified direction over the pair of lists {@code l1} and
   * {@code l2} starting with the value {@code init}. It is equivalent to:
   *
   * <pre>{@code List.foldr f' init (zipEq (l1, l2))}</pre>
   *
   * <p>where {@code f'} is {@code fn ((a,b),c) => f(a,b,c)} and ignoring
   * possible side effects of the function {@code f}.
   */
  LIST_PAIR_FOLDR_EQ(
      "ListPair",
      "foldrEq",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.fnType(
                          ts.tupleType(h.get(0), h.get(1), h.get(2)), h.get(2)),
                      h.get(2),
                      ts.tupleType(h.list(0), h.list(1)),
                      h.get(2)))),

  /**
   * Function "ListPair.map", of type "(&alpha; * &beta; &rarr; &gamma;) &rarr;
   * &alpha; list * &beta; list &rarr; &gamma; list".
   *
   * <p>"map f (l1, l2)" maps the function {@code f} over the list of pairs of
   * elements generated from left to right from the lists {@code l1} and {@code
   * l2}, returning the list of results. If the lists are of unequal lengths,
   * ignores the excess elements from the tail of the longer one. Equivalent to:
   *
   * <pre>{@code
   * List.map f (zip (l1, l2))
   * }</pre>
   *
   * <p>ignoring possible side effects of the function {@code f}.
   */
  LIST_PAIR_MAP(
      "ListPair",
      "map",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), h.get(2)),
                      ts.tupleType(h.list(0), h.list(1)),
                      h.list(2)))),

  /**
   * Function "ListPair.mapEq", of type "(&alpha; * &beta; &rarr; &gamma;)
   * &rarr; &alpha; list * &beta; list &rarr; &gamma; list".
   *
   * <p>"mapEq f (l1, l2)" maps the function {@code f} over the list of pairs of
   * elements generated from left to right from the lists {@code l1} and {@code
   * l2}, returning the list of results. If the lists are of unequal lengths,
   * raises {@link BuiltInExn#UNEQUAL_LENGTHS UnequalLengths}. Equivalent to:
   *
   * <pre>{@code
   * List.map f (zipEq (l1, l2))
   * }</pre>
   *
   * <p>ignoring possible side effects of the function {@code f}.
   */
  LIST_PAIR_MAP_EQ(
      "ListPair",
      "mapEq",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), h.get(2)),
                      ts.tupleType(h.list(0), h.list(1)),
                      h.list(2)))),

  /**
   * Function "ListPair.unzip", of type "(&alpha; * &beta;) list &rarr; &alpha;
   * list * &beta; list".
   *
   * <p>"unzip l" returns a pair of lists formed by splitting the elements of
   * {@code l}. This is the inverse of {@code zip} for equal length lists.
   */
  LIST_PAIR_UNZIP(
      "ListPair",
      "unzip",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.listType(ts.tupleType(h.get(0), h.get(1))),
                      ts.tupleType(h.list(0), h.list(1))))),

  /**
   * Function "ListPair.zip", of type "&alpha; list * &beta; list &rarr;
   * (&alpha; * &beta;) list".
   *
   * <p>"zip (l1, l2)" combines the two lists {@code l1} and {@code l2} into a
   * list of pairs, with the first element of each list comprising the first
   * element of the result, the second elements comprising the second element of
   * the result, and so on. If the lists are of unequal lengths, ignores the
   * excess elements from the tail of the longer one.
   */
  LIST_PAIR_ZIP(
      "ListPair",
      "zip",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.tupleType(h.list(0), h.list(1)),
                      ts.listType(ts.tupleType(h.get(0), h.get(1)))))),

  /**
   * Function "ListPair.zipEq", of type "&alpha; list * &beta; list &rarr;
   * (&alpha; * &beta;) list".
   *
   * <p>"zipEq (l1, l2)" combines the two lists {@code l1} and {@code l2} into a
   * list of pairs, with the first element of each list comprising the first
   * element of the result, the second elements comprising the second element of
   * the result, and so on. If the lists are of unequal lengths, raises the
   * exception {@link BuiltInExn#UNEQUAL_LENGTHS UnequalLengths}.
   */
  LIST_PAIR_ZIP_EQ(
      "ListPair",
      "zipEq",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.tupleType(h.list(0), h.list(1)),
                      ts.listType(ts.tupleType(h.get(0), h.get(1)))))),

  /**
   * Function "List.partition", of type "(&alpha; &rarr; bool) &rarr; &alpha;
   * list &rarr; &alpha; list * &alpha; list".
   *
   * <p>"partition f l" applies f to each element x of l, from left to right,
   * and returns a pair (pos, neg) where pos is the list of those x for which
   * {@code f x} evaluated to true, and neg is the list of those for which
   * {@code f x} evaluated to false. The elements of pos and neg retain the same
   * relative order they possessed in l.
   */
  LIST_PARTITION(
      "List",
      "partition",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      h.predicate(0),
                      h.list(0),
                      ts.tupleType(h.list(0), h.list(0))))),

  /**
   * Function "List.rev", of type "&alpha; list &rarr; &alpha; list".
   *
   * <p>"rev l" returns a list consisting of l's elements in reverse order.
   */
  LIST_REV(
      "List",
      "rev",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.list(0), h.list(0)))),

  /**
   * Function "List.revAppend", of type "&alpha; list * &alpha; list &rarr;
   * &alpha; list".
   *
   * <p>"revAppend (l1, l2)" returns (rev l1) @ l2.
   */
  LIST_REV_APPEND(
      "List",
      "revAppend",
      true,
      ts ->
          ts.forallType(
              1,
              h -> ts.fnType(ts.tupleType(h.list(0), h.list(0)), h.list(0)))),

  /**
   * Function "List.tabulate", of type "int * (int &rarr; &alpha;) &rarr;
   * &alpha; list".
   *
   * <p>"tabulate (n, f)" returns a list of length n equal to {@code [f(0),
   * f(1), ..., f(n-1)]}, created from left to right. It raises {@link
   * BuiltInExn#SIZE Size} if n &lt; 0.
   */
  LIST_TABULATE(
      "List",
      "tabulate",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.tupleType(INT, ts.fnType(INT, h.get(0))), h.list(0)))),

  /**
   * Function "List.take", of type "&alpha; list * int &rarr; &alpha; list".
   *
   * <p>"take (l, i)" returns the first i elements of the list l. It raises
   * {@link BuiltInExn#SUBSCRIPT Subscript} if i &lt; 0 or i &gt; length l. We
   * have {@code take(l, length l) = l}.
   */
  LIST_TAKE(
      "List",
      "take",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.list(0), INT), h.list(0)))),

  /**
   * Function "List.tl", of type "&alpha; list &rarr; &alpha; list".
   *
   * <p>"tl l" returns all but the first element of l. It raises {@link
   * BuiltInExn#EMPTY Empty} if l is nil.
   */
  LIST_TL(
      "List",
      "tl",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.list(0), h.list(0)))),

  /**
   * Function "Math.acos", of type "real &rarr; real".
   *
   * <p>"acos x" returns the arc cosine of x. acos is the inverse of cos. Its
   * result is guaranteed to be in the closed interval [0,pi]. If the magnitude
   * of x exceeds 1.0, returns NaN.
   */
  MATH_ACOS("Math", "acos", ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Math.asin", of type "real &rarr; real".
   *
   * <p>"asin x" returns the arc sine of x. asin is the inverse of sin. Its
   * result is guaranteed to be in the closed interval [-pi / 2, pi / 2]. If the
   * magnitude of x exceeds 1.0, returns NaN.
   */
  MATH_ASIN("Math", "asin", ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Math.atan", of type "real &rarr; real".
   *
   * <p>"atan x" returns the arc tangent of x. atan is the inverse of tan. For
   * finite arguments, the result is guaranteed to be in the open interval (-pi
   * / 2, pi / 2). If x is +infinity, it returns pi / 2; if x is -infinity, it
   * returns -pi / 2.
   */
  MATH_ATAN("Math", "atan", ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Math.atan2", of type "real * real &rarr; real".
   *
   * <p>"atan2 (x, y)" returns the arc tangent of (y / x) in the closed interval
   * [-pi, pi], corresponding to angles within +-180 degrees. The quadrant of
   * the resulting angle is determined using the signs of both x and y, and is
   * the same as the quadrant of the point (x, y). When x = 0, this corresponds
   * to an angle of 90 degrees, and the result is (real (sign y)) * pi / 2.0. It
   * holds that
   *
   * <pre> sign (cos (atan2 (y, x))) = sign (x)</pre>
   *
   * <p>and
   *
   * <pre>sign (sin (atan2 (y, x))) = sign (y)</pre>
   *
   * <p>except for inaccuracies incurred by the finite precision of real and the
   * approximation algorithms used to compute the mathematical functions. Rules
   * for exceptional cases are specified in the following table.
   *
   * <pre>{@code
   * y                 x         atan2(y, x)
   * ================= ========= ==========
   * +-0               0 < x     +-0
   * +-0               +0        +-0
   * +-0               x < 0     +-pi
   * +-0               -0        +-pi
   * y, 0 < y          +-0       pi/2
   * y, y < 0          +-0       -pi/2
   * +-y, finite y > 0 +infinity +-0
   * +-y, finite y > 0 -infinity +-pi
   * +-infinity        finite x  +-pi/2
   * +-infinity        +infinity +-pi/4
   * +-infinity        -infinity +-3pi/4
   * }</pre>
   */
  MATH_ATAN2("Math", "atan2", ts -> ts.fnType(ts.tupleType(REAL, REAL), REAL)),

  /**
   * Function "Math.cos", of type "real &rarr; real".
   *
   * <p>"cos x" returns the cosine of x, measured in radians. If x is an
   * infinity, returns NaN.
   */
  MATH_COS("Math", "cos", ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Math.cosh", of type "real &rarr; real".
   *
   * <p>"cosh x" returns the hyperbolic cosine of x, that is, (e(x) + e(-x)) /
   * 2. It has the properties cosh +-0 = 1, cosh +-infinity = +-infinity.
   */
  MATH_COSH("Math", "cosh", ts -> ts.fnType(REAL, REAL)),

  /**
   * Constant "Math.e", of type "real", is the base e (2.718281828...) of the
   * natural logarithm.
   */
  MATH_E("Math", "e", ts -> REAL),

  /**
   * Function "Math.exp", of type "real &rarr; real".
   *
   * <p>"exp x" returns e(x), i.e., e raised to the x(th) power. If x is
   * +infinity, it returns +infinity; if x is -infinity, it returns 0.
   */
  MATH_EXP("Math", "exp", ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Math.ln", of type "real &rarr; real".
   *
   * <p>"ln x" returns the natural logarithm (base e) of x. If {@code x < 0},
   * returns NaN; if {@code x = 0}, returns -infinity; if {@code x} is infinity,
   * returns infinity.
   */
  MATH_LN("Math", "ln", ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Math.log10", of type "real &rarr; real".
   *
   * <p>"log10 x" returns the decimal logarithm (base 10) of x. If {@code x <
   * 0}, returns NaN; if {@code x = 0}, returns -infinity; if {@code x} is
   * infinity, returns infinity.
   */
  MATH_LOG10("Math", "log10", ts -> ts.fnType(REAL, REAL)),

  /** Constant "Math.pi", of type "real" is the constant pi (3.141592653...). */
  MATH_PI("Math", "pi", ts -> REAL),

  /**
   * Function "Math.pow", of type "real * real &rarr; real".
   *
   * <p>"pow x" returns x(y), i.e., x raised to the y(th) power. For finite
   * {@code x} and {@code y}, this is well-defined when {@code x > 0}, or when
   * {@code x < 0} and {@code y} is integral. Rules for exceptional cases are
   * specified below.
   *
   * <pre>{@code
   * x                 y                             pow(x,y)
   * ================= ============================= ==========
   * x, including NaN  0                             1
   * |x| > 1           +infinity                     +infinity
   * |x| < 1           +infinity                     +0
   * |x| > 1           -infinity                     +0
   * |x| < 1           -infinity                     +infinity
   * +infinity         y > 0                         +infinity
   * +infinity         y < 0                         +0
   * -infinity         y > 0, odd integer            -infinity
   * -infinity         y > 0, not odd integer        +infinity
   * -infinity         y < 0, odd integer            -0
   * -infinity         y < 0, not odd integer        +0
   * x                 NaN                           NaN
   * NaN               y <> 0                        NaN
   * +-1               +-infinity                    NaN
   * finite x < 0      finite non-integer y          NaN
   * +-0               y < 0, odd integer            +-infinity
   * +-0               finite y < 0, not odd integer +infinity
   * +-0               y > 0, odd integer            +-0
   * +-0               y > 0, not odd integer        +0
   * }</pre>
   */
  MATH_POW("Math", "pow", ts -> ts.fnType(ts.tupleType(REAL, REAL), REAL)),

  /**
   * Function "Math.sin", of type "real &rarr; real".
   *
   * <p>"sin x" returns the sine of x, measured in radians. If x is an infinity,
   * returns NaN.
   */
  MATH_SIN("Math", "sin", ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Math.sinh", of type "real &rarr; real".
   *
   * <p>"sinh x" returns the hyperbolic sine of x, that is, (e(x) - e(-x)) / 2.
   * It has the property sinh +-0 = +-0, sinh +-infinity = +-infinity.
   */
  MATH_SINH("Math", "sinh", ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Math.sqrt", of type "real &rarr; real".
   *
   * <p>"sqrt x" returns the square root of {@code x}. sqrt (~0.0) = ~0.0. If
   * {@code x < 0}, it returns NaN.
   */
  MATH_SQRT("Math", "sqrt", ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Math.tan", of type "real &rarr; real".
   *
   * <p>"tan x" returns the tangent of x, measured in radians. If x is an
   * infinity, these returns NaN. Produces infinities at various finite values,
   * roughly corresponding to the singularities of the tangent function.
   */
  MATH_TAN("Math", "tan", ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Math.tanh", of type "real &rarr; real".
   *
   * <p>"tanh x" returns the hyperbolic tangent of x, that is, (sinh x) / (cosh
   * x). It has the properties tanh +-0 = +-0, tanh +-infinity = +-1.
   */
  MATH_TANH("Math", "tanh", ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Option.app", of type "(&alpha; &rarr; unit) &rarr; &alpha; option
   * &rarr; unit".
   *
   * <p>{@code app f opt} applies the function f to the value v if opt is
   * SOME(v), and otherwise does nothing.
   */
  OPTION_APP(
      "Option",
      "app",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.fnType(h.get(0), UNIT), h.option(0), UNIT))),

  /**
   * Function "Option.compose", of type "(&alpha; &rarr; &beta;) * (&gamma;
   * &rarr; &alpha; option) &rarr; &gamma; &rarr; &beta; option".
   *
   * <p>{@code compose (f, g) a} returns NONE if g(a) is NONE; otherwise, if
   * g(a) is SOME(v), it returns SOME(f v).
   *
   * <p>Thus, the compose function composes {@code f} with the partial function
   * {@code g} to produce another partial function. The expression compose
   * {@code (f, g)} is equivalent to {@code (map f) o g}.
   */
  OPTION_COMPOSE(
      "Option",
      "compose",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.tupleType(
                          ts.fnType(h.get(0), h.get(1)),
                          ts.fnType(h.get(2), h.option(0))),
                      h.get(2),
                      h.option(1)))),

  /**
   * Function "Option.composePartial", of type "(&alpha; &rarr; &beta; option) *
   * (&gamma; &rarr; &alpha; option) &rarr; &gamma; &rarr; &beta; option".
   *
   * <p>{@code composePartial (f, g) a} returns NONE if g(a) is NONE; otherwise,
   * if g(a) is SOME(v), it returns f(v).
   *
   * <p>Thus, the {@code composePartial} function composes the two partial
   * functions {@code f} and {@code g} to produce another partial function. The
   * expression {@code composePartial (f, g)} is equivalent to {@code
   * (mapPartial f) o g}.
   */
  OPTION_COMPOSE_PARTIAL(
      "Option",
      "composePartial",
      ts ->
          ts.forallType(
              3,
              h ->
                  ts.fnType(
                      ts.tupleType(
                          ts.fnType(h.get(0), h.option(1)),
                          ts.fnType(h.get(2), h.option(0))),
                      h.get(2),
                      h.option(1)))),

  /**
   * Function "Option.filter", of type "(&alpha; &rarr; bool) &rarr; &alpha;
   * &rarr; &alpha; option".
   *
   * <p>{@code filter f a} returns SOME(a) if f(a) is true and NONE otherwise.
   */
  OPTION_FILTER(
      "Option",
      "filter",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(ts.fnType(h.get(0), BOOL), h.get(0), h.option(0)))),

  /**
   * Function "Option.getOpt", of type "&alpha; option * &alpha; &rarr;
   * &alpha;".
   *
   * <p>{@code getOpt(opt, a)} returns v if opt is SOME(v); otherwise it returns
   * a.
   */
  OPTION_GET_OPT(
      "Option",
      "getOpt",
      true,
      ts ->
          ts.forallType(
              1,
              h -> ts.fnType(ts.tupleType(h.option(0), h.get(0)), h.get(0)))),

  /**
   * Function "Option.isSome", of type "&alpha; option &rarr; bool".
   *
   * <p>{@code isSome opt} returns true if opt is SOME(v); otherwise it returns
   * false.
   */
  OPTION_IS_SOME(
      "Option",
      "isSome",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.option(0), BOOL))),

  /**
   * Function "Option.join", of type "&alpha; option option &rarr; &alpha;
   * option".
   *
   * <p>{@code join opt} maps NONE to NONE and SOME(v) to v.
   *
   * <p>Because {@code join} is a keyword in Morel, you must quote the function
   * name using backticks. For example:
   *
   * <pre>{@code
   * Option.`join` (SOME (SOME 1));
   * > val it = SOME 1 : int option
   * }</pre>
   */
  OPTION_JOIN(
      "Option",
      "join",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.option(h.option(0)), h.option(0)))),

  /**
   * Function "Option.map", of type "(&alpha; &rarr; &beta;) &rarr; &alpha;
   * option &rarr; &beta; option".
   *
   * <p>{@code map f opt} maps NONE to NONE and SOME(v) to SOME(f v).
   */
  OPTION_MAP(
      "Option",
      "map",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), h.get(1)),
                      h.option(0),
                      h.option(1)))),

  /**
   * Function "Option.mapPartial", of type "(&alpha; &rarr; &beta; option)
   * &rarr; &alpha; option &rarr; &beta; option".
   *
   * <p>{@code mapPartial f opt} maps NONE to NONE and SOME(v) to f (v).
   */
  OPTION_MAP_PARTIAL(
      "Option",
      "mapPartial",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), h.option(1)),
                      h.option(0),
                      h.option(1)))),

  /**
   * Function "Option.valOf", of type "&alpha; option &rarr; &alpha;".
   *
   * <p>{@code valOf opt} returns v if opt is SOME(v); otherwise it raises
   * {@link BuiltInExn#OPTION Option}.
   */
  OPTION_VAL_OF(
      "Option",
      "valOf",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.option(0), h.get(0)))),

  /** Function "PP.align", of type "doc &rarr; doc". */
  PP_ALIGN(
      "PP",
      "align",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(doc, doc);
      }),

  /** Function "PP.beside", of type "doc * doc &rarr; doc". */
  PP_BESIDE(
      "PP",
      "beside",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.tupleType(doc, doc), doc);
      }),

  /** Function "PP.braces", of type "doc &rarr; doc". */
  PP_BRACES(
      "PP",
      "braces",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(doc, doc);
      }),

  /** Function "PP.brackets", of type "doc &rarr; doc". */
  PP_BRACKETS(
      "PP",
      "brackets",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(doc, doc);
      }),

  /** Function "PP.cat", of type "doc list &rarr; doc". */
  PP_CAT(
      "PP",
      "cat",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.listType(doc), doc);
      }),

  /** Value "PP.empty", of type "doc". */
  PP_EMPTY("PP", "empty", ts -> ts.lookup(Datatype.DOC)),

  /**
   * Function "PP.encloseSep", of type "doc * doc * doc * doc list &rarr; doc".
   */
  PP_ENCLOSE_SEP(
      "PP",
      "encloseSep",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(
            ts.tupleType(ImmutableList.of(doc, doc, doc, ts.listType(doc))),
            doc);
      }),

  /** Function "PP.fillCat", of type "doc list &rarr; doc". */
  PP_FILL_CAT(
      "PP",
      "fillCat",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.listType(doc), doc);
      }),

  /** Function "PP.fillSep", of type "doc list &rarr; doc". */
  PP_FILL_SEP(
      "PP",
      "fillSep",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.listType(doc), doc);
      }),

  /** Function "PP.group", of type "doc &rarr; doc". */
  PP_GROUP(
      "PP",
      "group",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(doc, doc);
      }),

  /** Function "PP.hang", of type "int * doc &rarr; doc". */
  PP_HANG(
      "PP",
      "hang",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.tupleType(INT, doc), doc);
      }),

  /** Value "PP.hardLine", of type "doc". */
  PP_HARD_LINE("PP", "hardLine", ts -> ts.lookup(Datatype.DOC)),

  /** Function "PP.hcat", of type "doc list &rarr; doc". */
  PP_HCAT(
      "PP",
      "hcat",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.listType(doc), doc);
      }),

  /** Function "PP.hsep", of type "doc list &rarr; doc". */
  PP_HSEP(
      "PP",
      "hsep",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.listType(doc), doc);
      }),

  /** Function "PP.indent", of type "int * doc &rarr; doc". */
  PP_INDENT(
      "PP",
      "indent",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.tupleType(INT, doc), doc);
      }),

  /** Value "PP.line", of type "doc". */
  PP_LINE("PP", "line", ts -> ts.lookup(Datatype.DOC)),

  /** Value "PP.lineBreak", of type "doc". */
  PP_LINE_BREAK("PP", "lineBreak", ts -> ts.lookup(Datatype.DOC)),

  /** Function "PP.nest", of type "int * doc &rarr; doc". */
  PP_NEST(
      "PP",
      "nest",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.tupleType(INT, doc), doc);
      }),

  /** Function "PP.pack", of type "doc * doc list &rarr; doc". */
  PP_PACK(
      "PP",
      "pack",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.tupleType(doc, ts.listType(doc)), doc);
      }),

  /** Function "PP.parens", of type "doc &rarr; doc". */
  PP_PARENS(
      "PP",
      "parens",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(doc, doc);
      }),

  /** Function "PP.punctuate", of type "doc * doc list &rarr; doc list". */
  PP_PUNCTUATE(
      "PP",
      "punctuate",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.tupleType(doc, ts.listType(doc)), ts.listType(doc));
      }),

  /** Function "PP.render", of type "int * doc &rarr; string". */
  PP_RENDER(
      "PP",
      "render",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.tupleType(INT, doc), STRING);
      }),

  /** Function "PP.sep", of type "doc list &rarr; doc". */
  PP_SEP(
      "PP",
      "sep",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.listType(doc), doc);
      }),

  /** Value "PP.softBreak", of type "doc". */
  PP_SOFT_BREAK("PP", "softBreak", ts -> ts.lookup(Datatype.DOC)),

  /** Value "PP.softLine", of type "doc". */
  PP_SOFT_LINE("PP", "softLine", ts -> ts.lookup(Datatype.DOC)),

  /** Function "PP.text", of type "string &rarr; doc". */
  PP_TEXT("PP", "text", ts -> ts.fnType(STRING, ts.lookup(Datatype.DOC))),

  /** Function "PP.vcat", of type "doc list &rarr; doc". */
  PP_VCAT(
      "PP",
      "vcat",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.listType(doc), doc);
      }),

  /** Function "PP.vsep", of type "doc list &rarr; doc". */
  PP_VSEP(
      "PP",
      "vsep",
      ts -> {
        final Type doc = ts.lookup(Datatype.DOC);
        return ts.fnType(ts.listType(doc), doc);
      }),

  /**
   * Function "Range.contains", of type "&alpha; range &rarr; &alpha; &rarr;
   * bool".
   */
  RANGE_CONTAINS(
      "Range",
      "contains",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.range(0), h.get(0), BOOL))),

  /**
   * Function "Range.complement" (on continuous_set), of type "&alpha;
   * continuous_set &rarr; &alpha; continuous_set".
   */
  RANGE_CONTINUOUS_SET_COMPLEMENT(
      "Range",
      "complement",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(h.continuousSet(0), h.continuousSet(0)))),

  /**
   * Function "Range.contains" (on continuous_set), of type "&alpha;
   * continuous_set &rarr; &alpha; &rarr; bool".
   */
  RANGE_CONTINUOUS_SET_CONTAINS(
      "Range",
      "contains",
      true,
      ts ->
          ts.forallType(1, h -> ts.fnType(h.continuousSet(0), h.get(0), BOOL))),

  /**
   * Function "Range.continuousSetOf", of type "&alpha; range list &rarr;
   * &alpha; continuous_set".
   */
  RANGE_CONTINUOUS_SET_OF(
      "Range",
      "continuousSetOf",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.listType(h.range(0)), h.continuousSet(0)))),

  /**
   * Function "Range.ranges" (on continuous_set), of type "&alpha;
   * continuous_set &rarr; &alpha; range list".
   */
  RANGE_CONTINUOUS_SET_RANGES(
      "Range",
      "ranges",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(h.continuousSet(0), ts.listType(h.range(0))))),

  /**
   * Function "Range.complement" (on discrete_set), of type "&alpha;
   * discrete_set &rarr; &alpha; discrete_set".
   */
  RANGE_DISCRETE_SET_COMPLEMENT(
      "Range",
      "complement",
      true,
      ts ->
          ts.forallType(1, h -> ts.fnType(h.discreteSet(0), h.discreteSet(0)))),

  /**
   * Function "Range.contains" (on discrete_set), of type "&alpha; discrete_set
   * &rarr; &alpha; &rarr; bool".
   */
  RANGE_DISCRETE_SET_CONTAINS(
      "Range",
      "contains",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.discreteSet(0), h.get(0), BOOL))),

  /**
   * Function "Range.discreteSetOf", of type "&alpha; range list &rarr; &alpha;
   * discrete_set".
   */
  RANGE_DISCRETE_SET_OF(
      "Range",
      "discreteSetOf",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.listType(h.range(0)), h.discreteSet(0)))),

  /**
   * Function "Range.ranges" (on discrete_set), of type "&alpha; discrete_set
   * &rarr; &alpha; range list".
   */
  RANGE_DISCRETE_SET_RANGES(
      "Range",
      "ranges",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(h.discreteSet(0), ts.listType(h.range(0))))),

  /**
   * Function "Range.toBag" (on discrete_set), of type "&alpha; discrete_set
   * &rarr; &alpha; bag".
   */
  RANGE_DISCRETE_SET_TO_BAG(
      "Range",
      "toBag",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.discreteSet(0), h.bag(0)))),

  /**
   * Function "Range.toList" (on discrete_set), of type "&alpha; discrete_set
   * &rarr; &alpha; list".
   */
  RANGE_DISCRETE_SET_TO_LIST(
      "Range",
      "toList",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.discreteSet(0), h.list(0)))),

  /**
   * Function "Range.flatten", of type "&alpha; range list &rarr; &alpha; list".
   *
   * <p>Enumerates the values in the given list of ranges, preserving the order
   * of first occurrence and dropping duplicates.
   */
  RANGE_FLATTEN(
      "Range",
      "flatten",
      ts ->
          ts.forallType(1, h -> ts.fnType(ts.listType(h.range(0)), h.list(0)))),

  /**
   * Function "Real.abs", of type "real &rarr; real".
   *
   * <p>Returns the absolute value of {@code r}.
   */
  REAL_ABS("Real", "abs", true, ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Real.ceil", of type "real &rarr; int".
   *
   * <p>Returns largest int not larger than {@code r}.
   */
  REAL_CEIL("Real", "ceil", true, ts -> ts.fnType(REAL, INT)),

  /**
   * Function "Real.checkFloat", of type "real &rarr; real".
   *
   * <p>"checkFloat x" raises {@link BuiltInExn#OVERFLOW Overflow} if {@code x}
   * is an infinity, and raises {@link BuiltInExn#DIV Div} if {@code x} is NaN.
   * Otherwise, it returns its argument.
   */
  REAL_CHECK_FLOAT("Real", "checkFloat", true, ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Real.compare", of type "real * real &rarr; real".
   *
   * <p>Returns {@code x} with the sign of {@code y}, even if y is NaN.
   */
  REAL_COMPARE(
      "Real",
      "compare",
      true,
      ts -> ts.fnType(ts.tupleType(REAL, REAL), ts.order())),

  /**
   * Function "Real.copySign", of type "real * real &rarr; real".
   *
   * <p>Returns {@code x} with the sign of {@code y}, even if y is NaN.
   */
  REAL_COPY_SIGN(
      "Real",
      "copySign",
      true,
      ts -> ts.fnType(ts.tupleType(REAL, REAL), REAL)),

  /** Function "Real./", of type "real * real &rarr; real". */
  REAL_DIVIDE("Real", "/", ts -> ts.fnType(ts.tupleType(REAL, REAL), REAL)),

  /**
   * Function "Real.floor", of type "real &rarr; int".
   *
   * <p>Returns smallest int not less than {@code r}.
   */
  REAL_FLOOR("Real", "floor", true, ts -> ts.fnType(REAL, INT)),

  /**
   * Function "Real.fmt", of type "StringCvt.realfmt &rarr; real &rarr; string".
   *
   * <p>{@code fmt spec r} converts {@code r} to a string according to {@code
   * spec}. Raises {@code Size} if {@code spec} is an invalid precision (e.g. a
   * negative count, or {@code GEN (SOME 0)}). The precision is validated as
   * soon as {@code spec} is bound.
   */
  REAL_FMT(
      "Real",
      "fmt",
      true,
      ts ->
          ts.fnType(
              ts.lookup(Datatype.STRING_CVT_REALFMT), ts.fnType(REAL, STRING))),

  /**
   * Function "Real.fromInt", of type "int &rarr; real". Converts the integer
   * {@code i} to a {@code real} value. If the absolute value of {@code i} is
   * larger than {@code maxFinite}, then the appropriate infinity is returned.
   * If {@code i} cannot be exactly represented as a {@code real} value, then
   * the current rounding mode is used to determine the resulting value. The
   * top-level function {@code real} is an alias for {@code Real.fromInt}.
   */
  REAL_FROM_INT("Real", "fromInt", ts -> ts.fnType(INT, REAL)),

  /**
   * Function "Real.fromManExp r", of type "{exp:int, man:real} &rarr; real"
   * returns <code>{man, exp}</code>, where {@code man} and {@code exp} are the
   * mantissa and exponent of r, respectively.
   */
  REAL_FROM_MAN_EXP(
      "Real",
      "fromManExp",
      ts ->
          ts.fnType(
              ts.recordType(RecordType.map("exp", INT, "man", REAL)), REAL)),

  /**
   * Function "Real.fromString s", of type "string &rarr; real option", scans a
   * {@code real} value from a {@code string}. Returns {@code SOME(r)} if a
   * {@code real} value can be scanned from a prefix of {@code s}, ignoring any
   * initial whitespace; otherwise, it returns {@code NONE}. This function is
   * equivalent to {@code StringCvt.scanString scan}.
   */
  REAL_FROM_STRING(
      "Real", "fromString", ts -> ts.fnType(STRING, ts.option(REAL))),

  /**
   * Function "Real.isFinite", of type "real &rarr; bool".
   *
   * <p>"isFinite x" returns true if {@code x} is neither NaN nor an infinity.
   */
  REAL_IS_FINITE("Real", "isFinite", true, ts -> ts.fnType(REAL, BOOL)),

  /**
   * Function "Real.isNan", of type "real &rarr; bool".
   *
   * <p>"isNan x" returns true if {@code x} is NaN.
   */
  REAL_IS_NAN("Real", "isNan", true, ts -> ts.fnType(REAL, BOOL)),

  /**
   * Function "Real.isNormal", of type "real &rarr; bool".
   *
   * <p>"isNormal x" returns true if {@code x} is normal, i.e., neither zero,
   * subnormal, infinite nor NaN.
   */
  REAL_IS_NORMAL("Real", "isNormal", true, ts -> ts.fnType(REAL, BOOL)),

  /**
   * Function "Real.max", of type "real * real &rarr; real".
   *
   * <p>Returns the returns the larger of the arguments. If exactly one argument
   * is NaN, returns the other argument. If both arguments are NaN, returns NaN.
   */
  REAL_MAX(
      "Real", "max", true, ts -> ts.fnType(ts.tupleType(REAL, REAL), REAL)),

  /**
   * Constant "Real.maxFinite", of type "real".
   *
   * <p>The maximum finite number.
   */
  REAL_MAX_FINITE("Real", "maxFinite", ts -> REAL),

  /**
   * Function "Real.min", of type "real * real &rarr; real".
   *
   * <p>Returns the returns the larger of the arguments. If exactly one argument
   * is NaN, returns the other argument. If both arguments are NaN, returns NaN.
   */
  REAL_MIN(
      "Real", "min", true, ts -> ts.fnType(ts.tupleType(REAL, REAL), REAL)),

  /**
   * Constant "Real.minNormalPos", of type "real".
   *
   * <p>The minimum non-zero normalized number.
   */
  REAL_MIN_NORMAL_POS("Real", "minNormalPos", ts -> REAL),

  /**
   * Constant "Real.minPos", of type "real".
   *
   * <p>The minimum non-zero positive number.
   */
  REAL_MIN_POS("Real", "minPos", ts -> REAL),

  /**
   * Constant "Real.negInf", of type "real".
   *
   * <p>The negative infinity value.
   */
  REAL_NEG_INF("Real", "negInf", ts -> REAL),

  /**
   * Operator "Real.=", of type "real * real &rarr; bool".
   *
   * <p>"x = y" returns true if {@code x} and {@code y} are equal.
   */
  REAL_OP_EQ("Real", "=", ts -> ts.fnType(ts.tupleType(REAL, REAL), BOOL)),

  /**
   * Operator "Real.&gt;=", of type "real * real &rarr; bool".
   *
   * <p>"x &ge; y" returns true if {@code x} is greater than or equal to {@code
   * y}. Returns false if either argument is NaN.
   */
  REAL_OP_GE("Real", ">=", ts -> ts.fnType(ts.tupleType(REAL, REAL), BOOL)),

  /**
   * Operator "Real.&gt;", of type "real * real &rarr; bool".
   *
   * <p>"x &gt; y" returns true if {@code x} is greater than {@code y}. Returns
   * false if either argument is NaN.
   */
  REAL_OP_GT("Real", ">", ts -> ts.fnType(ts.tupleType(REAL, REAL), BOOL)),

  /**
   * Operator "Real.&lt;=", of type "real * real &rarr; bool".
   *
   * <p>"x &le; y" returns true if {@code x} is less than or equal to {@code y}.
   * Returns false if either argument is NaN.
   */
  REAL_OP_LE("Real", "<=", ts -> ts.fnType(ts.tupleType(REAL, REAL), BOOL)),

  /**
   * Operator "Real.&lt;", of type "real * real &rarr; bool".
   *
   * <p>"x &lt; y" returns true if {@code x} is less than {@code y}. Returns
   * false if either argument is NaN.
   */
  REAL_OP_LT("Real", "<", ts -> ts.fnType(ts.tupleType(REAL, REAL), BOOL)),

  /**
   * Operator "Real.-", of type "real * real &rarr; real".
   *
   * <p>"x - y" returns the difference of {@code x} and {@code y}.
   */
  REAL_OP_MINUS("Real", "-", ts -> ts.fnType(ts.tupleType(REAL, REAL), REAL)),

  /**
   * Operator "Real.&lt;&gt;", of type "real * real &rarr; bool".
   *
   * <p>"x &lt;&gt; y" returns true if {@code x} and {@code y} are not equal.
   */
  REAL_OP_NE("Real", "<>", ts -> ts.fnType(ts.tupleType(REAL, REAL), BOOL)),

  /**
   * Operator "Real.~", of type "real &rarr; real".
   *
   * <p>"~ x" returns the negation of {@code x}.
   */
  REAL_OP_NEGATE("Real", "~", ts -> ts.fnType(REAL, REAL)),

  /**
   * Operator "Real.+", of type "real * real &rarr; real".
   *
   * <p>"x + y" returns the sum of {@code x} and {@code y}.
   */
  REAL_OP_PLUS("Real", "+", ts -> ts.fnType(ts.tupleType(REAL, REAL), REAL)),

  /**
   * Operator "Real.*", of type "real * real &rarr; real".
   *
   * <p>"x * y" returns the product of {@code x} and {@code y}.
   */
  REAL_OP_TIMES("Real", "*", ts -> ts.fnType(ts.tupleType(REAL, REAL), REAL)),

  /**
   * Constant "Real.posInf", of type "real".
   *
   * <p>The positive infinity value.
   */
  REAL_POS_INF("Real", "posInf", ts -> REAL),

  /**
   * Constant "Real.precision", of type "int".
   *
   * <p>The number of digits, each between 0 and {@code radix - 1}, in the
   * mantissa. Note that the precision includes the implicit (or hidden) bit
   * used in the IEEE representation (e.g., the value of Real64.precision is
   * 53).
   */
  REAL_PRECISION("Real", "precision", ts -> INT),

  /**
   * Constant "Real.radix", of type "int".
   *
   * <p>The base of the representation, e.g., 2 or 10 for IEEE floating point.
   */
  REAL_RADIX("Real", "radix", ts -> INT),

  /**
   * Function "Real.realCeil", of type "real &rarr; real".
   *
   * <p>Returns the smallest integer-valued real not less than {@code r}.
   */
  REAL_REAL_CEIL("Real", "realCeil", true, ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Real.realFloor", of type "real &rarr; real".
   *
   * <p>Returns the largest integer-valued real not larger than {@code r}.
   */
  REAL_REAL_FLOOR("Real", "realFloor", true, ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Real.realMod", of type "real * real &rarr; real".
   *
   * <p>Returns the fractional part of r. "realMod" is equivalent to "#frac o
   * split".
   */
  REAL_REAL_MOD("Real", "realMod", true, ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Real.realRound", of type "real &rarr; real".
   *
   * <p>Returns the integer-valued real nearest to {@code r}. In the case of a
   * tie, it rounds to the nearest even integer.
   */
  REAL_REAL_ROUND("Real", "realRound", true, ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Real.realTrunc", of type "real &rarr; real".
   *
   * <p>Returns the {@code r} rounded towards zero.
   */
  REAL_REAL_TRUNC("Real", "realTrunc", true, ts -> ts.fnType(REAL, REAL)),

  /**
   * Function "Real.rem", of type "real * real &rarr; real".
   *
   * <p>Returns the remainder {@code x - n * y}, where {@code n = trunc (x /
   * y)}. The result has the same sign as {@code x} and has absolute value less
   * than the absolute value of {@code y}. If {@code x} is an infinity or {@code
   * y} is 0, returns NaN. If {@code y} is an infinity, returns {@code x}.
   */
  REAL_REM(
      "Real", "rem", true, ts -> ts.fnType(ts.tupleType(REAL, REAL), REAL)),

  /**
   * Function "Real.round", of type "real &rarr; int".
   *
   * <p>Returns the integer nearest to {@code r}. In the case of a tie, it
   * rounds to the nearest even integer.
   */
  REAL_ROUND("Real", "round", true, ts -> ts.fnType(REAL, INT)),

  /**
   * Function "Real.sameSign", of type "real * real &rarr; bool".
   *
   * <p>Returns true if and only if {@code signBit r1} equals {@code signBit
   * r2}.
   */
  REAL_SAME_SIGN(
      "Real",
      "sameSign",
      true,
      ts -> ts.fnType(ts.tupleType(REAL, REAL), BOOL)),

  /**
   * Function "Real.scan", of type "(char, &alpha;) reader &rarr; (real,
   * &alpha;) reader".
   *
   * <p>"scan getc strm" reads a real from a prefix of "strm", after skipping
   * initial whitespace. It accepts "inf", "infinity" and "nan", in any case.
   */
  REAL_SCAN(
      "Real",
      "scan",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.reader(CHAR, h.get(0)), ts.reader(REAL, h.get(0))))),

  /**
   * Function "Real.sign", of type "real &rarr; int".
   *
   * <p>Returns ~1 if r is negative, 0 if r is zero, or 1 if r is positive. An
   * infinity returns its sign; a zero returns 0 regardless of its sign. It
   * raises {@link BuiltInExn#DOMAIN Domain} on NaN.
   */
  REAL_SIGN("Real", "sign", true, ts -> ts.fnType(REAL, INT)),

  /**
   * Function "Real.signBit", of type "real &rarr; bool".
   *
   * <p>Returns true if and only if the sign of {@code r} (infinities, zeros,
   * and NaN, included) is negative.
   */
  REAL_SIGN_BIT("Real", "signBit", true, ts -> ts.fnType(REAL, BOOL)),

  /**
   * Function "Real.split", of type "real &rarr; {frac:real, whole:real}".
   *
   * <p>Returns <code>{frac, whole}</code>, where {@code frac} and {@code whole}
   * are the fractional and integral parts of {@code r}, respectively.
   * Specifically, {@code whole} is integral, {@code |frac| < 1.0}, {@code
   * whole} and {@code frac} have the same sign as {@code r}, and {@code r =
   * whole + frac}.
   *
   * <p>This function is comparable to {@code modf} in the C library. If {@code
   * r} is +-infinity, {@code whole} is +-infinity and {@code frac} is +-0. If
   * {@code r} is NaN, both {@code whole} and {@code frac} are NaN.
   */
  REAL_SPLIT(
      "Real",
      "split",
      true,
      ts ->
          ts.fnType(
              REAL,
              ts.recordType(RecordType.map("frac", REAL, "whole", REAL)))),

  /**
   * Function "Real.fromManExp r", of type "{exp:int, man:real} &rarr; real"
   * returns <code>{man, exp}</code>, where {@code man} and {@code exp} are the
   * mantissa and exponent of r, respectively.
   */
  REAL_TO_MAN_EXP(
      "Real",
      "toManExp",
      true,
      ts ->
          ts.fnType(
              REAL, ts.recordType(RecordType.map("exp", INT, "man", REAL)))),

  /**
   * Function "Real.toString", of type "real &rarr; string".
   *
   * <p>"toString r" converts reals into strings. The value returned by {@code
   * toString t} is equivalent to:
   *
   * <pre>{@code
   * (fmt (StringCvt.GEN NONE) r)
   * }</pre>
   */
  REAL_TO_STRING("Real", "toString", true, ts -> ts.fnType(REAL, STRING)),

  /**
   * Function "Real.trunc", of type "real &rarr; int".
   *
   * <p>Returns {@code r} rounded towards zero.
   */
  REAL_TRUNC("Real", "trunc", true, ts -> ts.fnType(REAL, INT)),

  /**
   * Function "Real.unordered", of type "real * real &rarr; bool".
   *
   * <p>"unordered (x, y) returns true if {@code x} and {@code y} are unordered,
   * i.e., at least one of {@code x} and {@code y} is NaN.
   */
  REAL_UNORDERED(
      "Real",
      "unordered",
      true,
      ts -> ts.fnType(ts.tupleType(REAL, REAL), BOOL)),

  /**
   * Function "Relational.avg", aka "avg", whose type is overloaded: "int
   * collection &rarr; real", "real collection &rarr; real", "decimal collection
   * &rarr; decimal"; the collection is a list or a bag, whichever the argument
   * is.
   *
   * <p>Returns the mean of the elements, raising {@link BuiltInExn#EMPTY Empty}
   * if the collection is empty, as {@code min} and {@code max} do.
   *
   * <p>Often used with {@code group}:
   *
   * <pre>{@code
   * from e in emps
   *   group {deptno = #deptno e}
   *     compute {avgSal = avg over e.sal}
   * }</pre>
   */
  RELATIONAL_AVG("Relational", "avg", true, ts -> avgType(ts, false)),

  /**
   * Function "Relational.avgOpt", aka "avgOpt", of type "int collection &rarr;
   * real option" (overloaded as {@code avg} is).
   *
   * <p>Returns {@code SOME} of the mean of the elements, as {@code avg} does,
   * or {@code NONE} if the collection is empty.
   */
  RELATIONAL_AVG_OPT("Relational", "avgOpt", true, ts -> avgType(ts, true)),

  /**
   * Function "Relational.avgSome", aka "avgSome", of type "int option
   * collection &rarr; real option" (overloaded as {@code avg} is).
   *
   * <p>Returns {@code SOME} of the mean of the values of the {@code SOME}
   * elements, ignoring {@code NONE}, or {@code NONE} if there are none; SQL's
   * {@code AVG}.
   */
  RELATIONAL_AVG_SOME("Relational", "avgSome", true, ts -> avgSomeType(ts)),

  /**
   * Function "Relational.compare", of type "&alpha; * &alpha; &rarr; order".
   *
   * <p>Returns the result of comparing the two values. Comparison is defined
   * based on the structure of the types:
   *
   * <ul>
   *   <li>Primitive types compare as usual;
   *   <li>The {@code descending} type compares in the opposite direction to its
   *       wrapped type;
   *   <li>Tuple types compare lexicographically;
   *   <li>Record types compare lexicographically based on their fields in
   *       alphabetical order;
   *   <li>The {@code option} type compares with {@code NONE} being greater than
   *       all {@code SOME} values, and {@code SOME} values comparing according
   *       to their wrapped type;
   *   <li>{@code list} types compare lexicographically.
   * </ul>
   */
  RELATIONAL_COMPARE(
      "Relational",
      "compare",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.get(0), h.get(0)), ts.order()))),

  /**
   * Function "Relational.count", aka "count", of type "&alpha; collection
   * &rarr; int"; the collection is a list or a bag, whichever the argument is.
   *
   * <p>Returns the number of elements, whatever they are.
   *
   * <p>Often used with {@code group}:
   *
   * <pre>{@code
   * from e in emps
   *   group {deptno = #deptno e}
   *     compute {c = count over ()}
   * }</pre>
   */
  RELATIONAL_COUNT(
      "Relational",
      "count",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.collection(0), INT))),

  /**
   * Function "Relational.countSome", aka "countSome", of type "&alpha; option
   * collection &rarr; int".
   *
   * <p>Returns the number of {@code SOME} elements; SQL's {@code COUNT(x)}.
   */
  RELATIONAL_COUNT_SOME(
      "Relational",
      "countSome",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.collectionType(h.option(0)), INT))),

  /**
   * Function "Relational.empty", aka "empty", of type "&alpha; collection
   * &rarr; bool"; the collection is a list or a bag, whichever the argument is.
   *
   * <p>For example,
   *
   * <pre>{@code
   * from d in depts
   * where empty (
   *   from e in emps
   *   where e.deptno = d.deptno
   *   andalso e.job = "CLERK")
   * }</pre>
   *
   * <p>In idiomatic Morel, that would be written using {@code exists}:
   *
   * <pre>{@code
   * from d in depts
   * where not (exists e in emps
   *   where e.deptno = d.deptno
   *   andalso e.job = "CLERK")
   * }</pre>
   *
   * <p>{@code empty collection} is equivalent to {@code not (exists
   * collection)}, but the former may be more convenient, because it requires
   * fewer parentheses.
   */
  RELATIONAL_EMPTY(
      "Relational",
      "empty",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.collection(0), BOOL))),

  /**
   * Function "Relational.iterate", aka "iterate", of type "&alpha; collection
   * &rarr; (&alpha; collection * &alpha; collection &rarr; &alpha; collection)
   * &rarr; &alpha; collection"; the collection is a list or a bag, whichever
   * the argument is, and the result is the same.
   *
   * <p>"iterate initialList listUpdate" computes a fixed point, starting with a
   * list and iterating by passing it to a function.
   */
  RELATIONAL_ITERATE(
      "Relational",
      "iterate",
      true,
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      h.collection(0),
                      ts.fnType(
                          ts.tupleType(h.collection(0), h.collection(0)),
                          h.collection(0)),
                      h.collection(0)))),

  /**
   * Function "Relational.max", aka "max", of type "&alpha; collection &rarr;
   * &alpha;" (where &alpha; must be comparable); the collection is a list or a
   * bag, whichever the argument is.
   *
   * <p>Returns the greatest element, by {@code Relational.compare}, raising
   * {@link BuiltInExn#EMPTY Empty} if the collection is empty.
   */
  RELATIONAL_MAX(
      "Relational",
      "max",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.collection(0), h.get(0)))),

  /**
   * Function "Relational.maxBy", aka "maxBy", of type "(&alpha; &rarr; &beta;)
   * &rarr; &alpha; collection &rarr; &alpha;" (where &beta; must be
   * comparable); the collection is a list or a bag, whichever the argument is.
   *
   * <p>"maxBy keyFn collection" returns the element of {@code collection} for
   * which {@code keyFn} gives the greatest key. For example,
   *
   * <pre>{@code
   * maxBy String.size ["john", "paul", "george", "ringo"]
   * }</pre>
   *
   * <p>returns {@code "george"}.
   *
   * <p>Often used with {@code group} to deduplicate whole rows:
   *
   * <pre>{@code
   * from p in product_versions
   * group {p.id}
   *   compute {latest = maxBy #version over p}
   * }</pre>
   *
   * <p>If several elements are tied for the greatest key, and the input is
   * unordered, it is not specified which of them is returned. It raises {@link
   * BuiltInExn#EMPTY Empty} if the collection is empty.
   */
  RELATIONAL_MAX_BY(
      "Relational",
      "maxBy",
      false,
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), h.get(1)),
                      h.collection(0),
                      h.get(0)))),

  /**
   * Function "Relational.maxOpt", aka "maxOpt", of type "&alpha; collection
   * &rarr; &alpha; option" (where &alpha; must be comparable).
   *
   * <p>Returns {@code SOME} of the greatest element, or {@code NONE} if the
   * collection is empty.
   */
  RELATIONAL_MAX_OPT(
      "Relational",
      "maxOpt",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.collection(0), h.option(0)))),

  /**
   * Function "Relational.maxSome", aka "maxSome", of type "&alpha; option
   * collection &rarr; &alpha; option" (where &alpha; must be comparable).
   *
   * <p>Returns the greatest value of the {@code SOME} elements, ignoring {@code
   * NONE}, or {@code NONE} if there are none; SQL's {@code MAX}.
   */
  RELATIONAL_MAX_SOME(
      "Relational",
      "maxSome",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.collectionType(h.option(0)), h.option(0)))),

  /**
   * Function "Relational.min", aka "min", of type "&alpha; collection &rarr;
   * &alpha;" (where &alpha; must be comparable); the collection is a list or a
   * bag, whichever the argument is.
   *
   * <p>Returns the least element, by {@code Relational.compare}, raising {@link
   * BuiltInExn#EMPTY Empty} if the collection is empty.
   */
  RELATIONAL_MIN(
      "Relational",
      "min",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.collection(0), h.get(0)))),

  /**
   * Function "Relational.minBy", aka "minBy", of type "(&alpha; &rarr; &beta;)
   * &rarr; &alpha; collection &rarr; &alpha;" (where &beta; must be
   * comparable); the collection is a list or a bag, whichever the argument is.
   *
   * <p>"minBy keyFn collection" returns the element of {@code collection} for
   * which {@code keyFn} gives the least key. For example,
   *
   * <pre>{@code
   * minBy String.size ["john", "paul", "george", "ringo"]
   * }</pre>
   *
   * <p>returns {@code "john"}.
   *
   * <p>If several elements are tied for the least key, and the input is
   * unordered, it is not specified which of them is returned. It raises {@link
   * BuiltInExn#EMPTY Empty} if the collection is empty.
   */
  RELATIONAL_MIN_BY(
      "Relational",
      "minBy",
      false,
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), h.get(1)),
                      h.collection(0),
                      h.get(0)))),

  /**
   * Function "Relational.minOpt", aka "minOpt", of type "&alpha; collection
   * &rarr; &alpha; option" (where &alpha; must be comparable).
   *
   * <p>Returns {@code SOME} of the least element, or {@code NONE} if the
   * collection is empty.
   */
  RELATIONAL_MIN_OPT(
      "Relational",
      "minOpt",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.collection(0), h.option(0)))),

  /**
   * Function "Relational.minSome", aka "minSome", of type "&alpha; option
   * collection &rarr; &alpha; option" (where &alpha; must be comparable).
   *
   * <p>Returns the least value of the {@code SOME} elements, ignoring {@code
   * NONE}, or {@code NONE} if there are none; SQL's {@code MIN}.
   */
  RELATIONAL_MIN_SOME(
      "Relational",
      "minSome",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.collectionType(h.option(0)), h.option(0)))),

  /**
   * Function "Relational.nonEmpty", of type "&alpha; collection &rarr; bool";
   * the collection is a list or a bag, whichever the argument is.
   *
   * <p>For example,
   *
   * <pre>{@code
   * from d in depts
   * where nonEmpty (
   *   from e in emps
   *   where e.deptno = d.deptno
   *   andalso e.job = "CLERK")
   * }</pre>
   *
   * <p>In idiomatic Morel, that would be written using {@code exists}:
   *
   * <pre>{@code
   * from d in depts
   * where (exists e in emps
   *   where e.deptno = d.deptno
   *   andalso e.job = "CLERK")
   * }</pre>
   */
  RELATIONAL_NON_EMPTY(
      "Relational",
      "nonEmpty",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.collection(0), BOOL))),

  /**
   * Function "Relational.only", aka "only", of type "&alpha; collection &rarr;
   * &alpha;"; the collection is a list or a bag, whichever the argument is.
   *
   * <p>"only collection" returns the only element of {@code collection}. It
   * raises {@link BuiltInExn#EMPTY Empty} if {@code collection} is nil, {@link
   * BuiltInExn#SIZE Size} if {@code collection} has more than one element.
   *
   * <p>"only" allows you to write the equivalent of a scalar sub-query:
   *
   * <pre>{@code
   * from e in emps
   * yield {e.ename, dname = only (from d in depts
   *                               where d.deptno = e.deptno
   *                               yield d.dname)}
   * }</pre>
   */
  RELATIONAL_ONLY(
      "Relational",
      "only",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.collection(0), h.get(0)))),

  /**
   * Function "Relational.stddevPop", aka "stddevPop", of type "int collection
   * &rarr; real" (overloaded: the elements may be int, real or decimal).
   *
   * <p>Returns the population standard deviation of the elements. Raises {@code
   * Empty} if the collection is empty.
   */
  RELATIONAL_STDDEV_POP(
      "Relational", "stddevPop", true, ts -> deviationType(ts, false, false)),

  /**
   * Function "Relational.stddevPopOpt", aka "stddevPopOpt", of type "int
   * collection &rarr; real option" (overloaded as {@code stddevPop} is).
   *
   * <p>Returns {@code SOME} of the population standard deviation of the
   * elements, as {@code stddevPop} does, or {@code NONE} if the collection is
   * empty.
   */
  RELATIONAL_STDDEV_POP_OPT(
      "Relational", "stddevPopOpt", true, ts -> deviationType(ts, true, false)),

  /**
   * Function "Relational.stddevPopSome", aka "stddevPopSome", of type "int
   * option collection &rarr; real option" (overloaded as {@code stddevPop} is).
   *
   * <p>Returns {@code SOME} of the population standard deviation of the values
   * of the {@code SOME} elements, ignoring {@code NONE}, or {@code NONE} if
   * there are none; SQL's {@code STDDEV_POP}.
   */
  RELATIONAL_STDDEV_POP_SOME(
      "Relational", "stddevPopSome", true, ts -> deviationType(ts, true, true)),

  /**
   * Function "Relational.stddevSamp", aka "stddevSamp", of type "int collection
   * &rarr; real" (overloaded: the elements may be int, real or decimal).
   *
   * <p>Returns the sample standard deviation of the elements. Raises {@code
   * Empty} if the collection has fewer than two elements.
   */
  RELATIONAL_STDDEV_SAMP(
      "Relational", "stddevSamp", true, ts -> deviationType(ts, false, false)),

  /**
   * Function "Relational.stddevSampOpt", aka "stddevSampOpt", of type "int
   * collection &rarr; real option" (overloaded as {@code stddevSamp} is).
   *
   * <p>Returns {@code SOME} of the sample standard deviation of the elements,
   * as {@code stddevSamp} does, or {@code NONE} if the collection has fewer
   * than two elements.
   */
  RELATIONAL_STDDEV_SAMP_OPT(
      "Relational",
      "stddevSampOpt",
      true,
      ts -> deviationType(ts, true, false)),

  /**
   * Function "Relational.stddevSampSome", aka "stddevSampSome", of type "int
   * option collection &rarr; real option" (overloaded as {@code stddevSamp}
   * is).
   *
   * <p>Returns {@code SOME} of the sample standard deviation of the values of
   * the {@code SOME} elements, ignoring {@code NONE}, or {@code NONE} if there
   * are fewer than two; SQL's {@code STDDEV_SAMP}.
   */
  RELATIONAL_STDDEV_SAMP_SOME(
      "Relational",
      "stddevSampSome",
      true,
      ts -> deviationType(ts, true, true)),

  /**
   * Function "Relational.sum", aka "sum", of type "&alpha; collection &rarr;
   * &alpha;" (where &alpha; must be numeric); the collection is a list or a
   * bag, whichever the argument is.
   *
   * <p>Returns 0 if the collection is empty.
   *
   * <p>Often used with {@code group}:
   *
   * <pre>{@code
   * from e in emps
   * group {deptno = #deptno e}
   *   compute {sumId = sum over #id e}
   * }</pre>
   */
  RELATIONAL_SUM(
      "Relational",
      "sum",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.collection(0), h.get(0)))),

  /**
   * Function "Relational.sumOpt", aka "sumOpt", of type "&alpha; collection
   * &rarr; &alpha; option" (where &alpha; is int, real or decimal).
   *
   * <p>Returns {@code SOME} of the sum of the elements, or {@code NONE} if the
   * collection is empty.
   */
  RELATIONAL_SUM_OPT(
      "Relational",
      "sumOpt",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.collection(0), h.option(0)))),

  /**
   * Function "Relational.sumSome", aka "sumSome", of type "&alpha; option
   * collection &rarr; &alpha; option" (where &alpha; is int, real or decimal).
   *
   * <p>Returns {@code SOME} of the sum of the values of the {@code SOME}
   * elements, ignoring {@code NONE}, or {@code NONE} if there are none; SQL's
   * {@code SUM}.
   */
  RELATIONAL_SUM_SOME(
      "Relational",
      "sumSome",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.collectionType(h.option(0)), h.option(0)))),

  /**
   * Function "Relational.varPop", aka "varPop", of type "int collection &rarr;
   * real" (overloaded: the elements may be int, real or decimal).
   *
   * <p>Returns the population variance of the elements. Raises {@code Empty} if
   * the collection is empty.
   */
  RELATIONAL_VAR_POP(
      "Relational", "varPop", true, ts -> deviationType(ts, false, false)),

  /**
   * Function "Relational.varPopOpt", aka "varPopOpt", of type "int collection
   * &rarr; real option" (overloaded as {@code varPop} is).
   *
   * <p>Returns {@code SOME} of the population variance of the elements, as
   * {@code varPop} does, or {@code NONE} if the collection is empty.
   */
  RELATIONAL_VAR_POP_OPT(
      "Relational", "varPopOpt", true, ts -> deviationType(ts, true, false)),

  /**
   * Function "Relational.varPopSome", aka "varPopSome", of type "int option
   * collection &rarr; real option" (overloaded as {@code varPop} is).
   *
   * <p>Returns {@code SOME} of the population variance of the values of the
   * {@code SOME} elements, ignoring {@code NONE}, or {@code NONE} if there are
   * none; SQL's {@code VAR_POP}.
   */
  RELATIONAL_VAR_POP_SOME(
      "Relational", "varPopSome", true, ts -> deviationType(ts, true, true)),

  /**
   * Function "Relational.varSamp", aka "varSamp", of type "int collection
   * &rarr; real" (overloaded: the elements may be int, real or decimal).
   *
   * <p>Returns the sample variance of the elements. Raises {@code Empty} if the
   * collection has fewer than two elements.
   */
  RELATIONAL_VAR_SAMP(
      "Relational", "varSamp", true, ts -> deviationType(ts, false, false)),

  /**
   * Function "Relational.varSampOpt", aka "varSampOpt", of type "int collection
   * &rarr; real option" (overloaded as {@code varSamp} is).
   *
   * <p>Returns {@code SOME} of the sample variance of the elements, as {@code
   * varSamp} does, or {@code NONE} if the collection has fewer than two
   * elements.
   */
  RELATIONAL_VAR_SAMP_OPT(
      "Relational", "varSampOpt", true, ts -> deviationType(ts, true, false)),

  /**
   * Function "Relational.varSampSome", aka "varSampSome", of type "int option
   * collection &rarr; real option" (overloaded as {@code varSamp} is).
   *
   * <p>Returns {@code SOME} of the sample variance of the values of the {@code
   * SOME} elements, ignoring {@code NONE}, or {@code NONE} if there are fewer
   * than two; SQL's {@code VAR_SAMP}.
   */
  RELATIONAL_VAR_SAMP_SOME(
      "Relational", "varSampSome", true, ts -> deviationType(ts, true, true)),

  /**
   * Function "Spark.catalog", of type "connection &rarr; {...}".
   *
   * <p>"catalog c" returns the root of the catalog of connection c: a
   * progressively typed record whose fields are databases, whose fields in turn
   * are tables, each a bag of records.
   */
  SPARK_CATALOG(
      "Spark",
      "catalog",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.CONNECTION), progressiveUnit(ts))),

  /**
   * Function "Spark.close", of type "connection &rarr; unit".
   *
   * <p>"close c" closes connection c. Any later use of it raises {@code Spark}.
   */
  SPARK_CLOSE(
      "Spark",
      "close",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.CONNECTION), UNIT)),

  /**
   * Function "Spark.connect", of type "string &rarr; {catalog: {...},
   * connection: connection}".
   *
   * <p>"connect uri" opens a connection to the Spark Connect server at uri
   * (such as "sc://localhost:15002"), or the offline connection whose catalog
   * is the session's foreign data sets if uri is "mock:". Returns a record
   * whose "connection" field is the connection and whose "catalog" field is the
   * root of its catalog.
   */
  SPARK_CONNECT(
      "Spark", "connect", ts -> ts.fnType(STRING, connectionRecord(ts))),

  /**
   * Function "Spark.connectDefault", of type "unit &rarr; {catalog: {...},
   * connection: connection}".
   *
   * <p>"connectDefault ()" opens a connection to the server named by the
   * SPARK_REMOTE environment variable, as "connect" does.
   */
  SPARK_CONNECT_DEFAULT(
      "Spark", "connectDefault", ts -> ts.fnType(UNIT, connectionRecord(ts))),

  /**
   * Function "Spark.execute", of type "(&alpha;, &beta;) plan * &alpha; &rarr;
   * &beta;".
   *
   * <p>"execute (p, a)" runs plan p on its connection, with argument a, and
   * returns what it computes.
   */
  SPARK_EXECUTE(
      "Spark",
      "execute",
      true,
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.tupleType(planType(ts, h.get(0), h.get(1)), h.get(0)),
                      h.get(1)))),

  /**
   * Function "Spark.prepare", of type "connection * (&alpha; &rarr; &beta;)
   * &rarr; (&alpha;, &beta;) plan".
   *
   * <p>"prepare (c, f)" translates f into a plan that computes the same
   * function on connection c.
   *
   * <p>It is an intrinsic: it reads the parse tree of f rather than evaluating
   * it, and is expanded where it is resolved, as {@link #SYS_PLAN_OF} is; see
   * {@code Resolver.toCore(Ast.Apply)}.
   */
  SPARK_PREPARE(
      "Spark",
      "prepare",
      true,
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.tupleType(
                          ts.lookup(Eqtype.CONNECTION),
                          ts.fnType(h.get(0), h.get(1))),
                      planType(ts, h.get(0), h.get(1))))),

  /**
   * Function "Spark.remote", of type "connection * (&alpha; &rarr; &beta;)
   * &rarr; &alpha; &rarr; &beta;".
   *
   * <p>"remote (c, f)" is f prepared on connection c and executed there: a
   * function of the same type as f that computes what f computes.
   *
   * <p>Like {@link #SPARK_PREPARE}, which it is built on, it is an intrinsic,
   * and reads the parse tree of f rather than evaluating it.
   */
  SPARK_REMOTE(
      "Spark",
      "remote",
      true,
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.tupleType(
                          ts.lookup(Eqtype.CONNECTION),
                          ts.fnType(h.get(0), h.get(1))),
                      ts.fnType(h.get(0), h.get(1))))),

  /**
   * Function "Spark.toString", of type "(&alpha;, &beta;) plan &rarr; string".
   *
   * <p>"toString p" is the plan as text, in Spark's protobuf text format.
   */
  SPARK_TO_STRING(
      "Spark",
      "toString",
      true,
      ts ->
          ts.forallType(
              2, h -> ts.fnType(planType(ts, h.get(0), h.get(1)), STRING))),

  /**
   * Function "Spark.using", of type "(connection * &alpha; &rarr; &beta;)
   * &rarr; &alpha; &rarr; &beta;".
   *
   * <p>"using f" returns a function that opens the default connection, applies
   * f to the connection and its argument, and closes the connection afterwards,
   * whether or not f raised.
   */
  SPARK_USING(
      "Spark",
      "using",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(
                          ts.tupleType(ts.lookup(Eqtype.CONNECTION), h.get(0)),
                          h.get(1)),
                      ts.fnType(h.get(0), h.get(1))))),

  /**
   * Function "String.collate", of type "(char * char &rarr; order) &rarr;
   * string * string &rarr; order".
   */
  STRING_COLLATE(
      "String",
      "collate",
      ts ->
          ts.fnType(
              ts.fnType(ts.tupleType(CHAR, CHAR), ts.order()),
              ts.tupleType(STRING, STRING),
              ts.order())),

  /** Function "String.compare", of type "string * string &rarr; order". */
  STRING_COMPARE(
      "String",
      "compare",
      true,
      ts -> ts.fnType(ts.tupleType(STRING, STRING), ts.order())),

  /**
   * Function "String.concat", of type "string list &rarr; string".
   *
   * <p>"concat l" is the concatenation of all the strings in l. This raises
   * {@link BuiltInExn#SIZE Size} if the sum of all the sizes is greater than
   * maxSize.
   */
  STRING_CONCAT(
      "String", "concat", ts -> ts.fnType(ts.listType(STRING), STRING)),

  /**
   * Function "String.concatWith", of type "string &rarr; string list &rarr;
   * string".
   *
   * <p>"concatWith s l" returns the concatenation of the strings in the list l
   * using the string s as a separator. This raises {@link BuiltInExn#SIZE Size}
   * if the size of the resulting string would be greater than maxSize.
   */
  STRING_CONCAT_WITH(
      "String",
      "concatWith",
      ts -> ts.fnType(STRING, ts.listType(STRING), STRING)),

  /**
   * Function "StringCvt.dropl", of type "(char &rarr; bool) &rarr; (char,
   * &alpha;) reader &rarr; &alpha; &rarr; &alpha;".
   *
   * <p>"dropl f rdr src" drops the longest prefix of "src" whose characters
   * satisfy "f".
   */
  STRING_CVT_DROPL(
      "StringCvt",
      "dropl",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.fnType(CHAR, BOOL),
                      ts.reader(CHAR, h.get(0)),
                      h.get(0),
                      h.get(0)))),

  /**
   * Function "StringCvt.padLeft", of type "char &rarr; int &rarr; string &rarr;
   * string".
   *
   * <p>{@code padLeft c i s} returns {@code s} padded on the left with {@code
   * c} characters so that the result has length at least {@code i}. If {@code
   * s} is already at least {@code i} characters long, it is returned unchanged.
   */
  STRING_CVT_PAD_LEFT(
      "StringCvt", "padLeft", ts -> ts.fnType(CHAR, INT, STRING, STRING)),

  /**
   * Function "StringCvt.padRight", of type "char &rarr; int &rarr; string
   * &rarr; string".
   *
   * <p>{@code padRight c i s} returns {@code s} padded on the right with {@code
   * c} characters so that the result has length at least {@code i}. If {@code
   * s} is already at least {@code i} characters long, it is returned unchanged.
   */
  STRING_CVT_PAD_RIGHT(
      "StringCvt", "padRight", ts -> ts.fnType(CHAR, INT, STRING, STRING)),

  /**
   * Function "StringCvt.scanString", of type "((char, &beta;) reader &rarr;
   * (&alpha;, &beta;) reader) &rarr; string &rarr; &alpha; option".
   *
   * <p>"scanString f s" scans the string "s" using the scanner "f", and returns
   * "SOME a" if "f" reads a value "a" from a prefix of "s", "NONE" otherwise.
   * The stream that "f" reads from is a position in "s", but its type is a
   * variable, so that "f" cannot rely on what it is.
   */
  STRING_CVT_SCAN_STRING(
      "StringCvt",
      "scanString",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(
                          ts.reader(CHAR, h.get(0)),
                          ts.reader(h.get(1), h.get(0))),
                      STRING,
                      ts.option(h.get(1))))),

  /**
   * Function "StringCvt.skipWS", of type "(char, &alpha;) reader &rarr; &alpha;
   * &rarr; &alpha;".
   *
   * <p>"skipWS rdr src" drops any leading whitespace from "src".
   */
  STRING_CVT_SKIP_WS(
      "StringCvt",
      "skipWS",
      ts ->
          ts.forallType(
              1,
              h -> ts.fnType(ts.reader(CHAR, h.get(0)), h.get(0), h.get(0)))),

  /**
   * Function "StringCvt.splitl", of type "(char &rarr; bool) &rarr; (char,
   * &alpha;) reader &rarr; &alpha; &rarr; string * &alpha;".
   *
   * <p>"splitl f rdr src" reads from "src" the longest prefix of characters
   * satisfying "f", and returns it with the rest of "src".
   */
  STRING_CVT_SPLITL(
      "StringCvt",
      "splitl",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.fnType(CHAR, BOOL),
                      ts.reader(CHAR, h.get(0)),
                      h.get(0),
                      ts.tupleType(STRING, h.get(0))))),

  /**
   * Function "StringCvt.takel", of type "(char &rarr; bool) &rarr; (char,
   * &alpha;) reader &rarr; &alpha; &rarr; string".
   *
   * <p>"takel f rdr src" returns the longest prefix of "src" whose characters
   * satisfy "f".
   */
  STRING_CVT_TAKEL(
      "StringCvt",
      "takel",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.fnType(CHAR, BOOL),
                      ts.reader(CHAR, h.get(0)),
                      h.get(0),
                      STRING))),

  /**
   * Function "String.explode", of type "string &rarr; char list".
   *
   * <p>"explode s" is the list of characters in the string s.
   */
  STRING_EXPLODE(
      "String", "explode", true, ts -> ts.fnType(STRING, ts.listType(CHAR))),

  /**
   * Function "String.extract", of type "string * int * int option &rarr;
   * string".
   *
   * <p>"extract (s, i, NONE)" and "extract (s, i, SOME j)" return substrings of
   * {@code s}. The first returns the substring of {@code s} from the {@code
   * i}<sup>th</sup> character to the end of the string, i.e., the string {@code
   * s[i..|s|-1]}. This raises {@link BuiltInExn#SUBSCRIPT Subscript} if {@code
   * i < 0} or {@code |s| < i}.
   *
   * <p>The second form returns the substring of size {@code j} starting at
   * index {@code i}, i.e., the {@code string s[i..i+j-1]}. It raises {@link
   * BuiltInExn#SUBSCRIPT Subscript} if {@code i < 0} or {@code j < 0} or {@code
   * |s| < i + j}. Note that, if defined, extract returns the empty string when
   * {@code i = |s|}.
   */
  STRING_EXTRACT(
      "String",
      "extract",
      true,
      ts -> ts.fnType(ts.tupleType(STRING, INT, ts.option(INT)), STRING)),

  /**
   * Function "String.fields", of type "(char &rarr; bool) &rarr; string &rarr;
   * string list".
   */
  STRING_FIELDS(
      "String",
      "fields",
      ts -> ts.fnType(ts.fnType(CHAR, BOOL), STRING, ts.listType(STRING))),

  /**
   * Function "String.fromCString", of type "string &rarr; string option".
   *
   * <p>"fromCString s" scans {@code s} as a string in the C language,
   * converting C escape sequences into the characters they denote. It returns
   * {@code NONE} unless the whole of {@code s} is scanned; unlike {@link
   * #STRING_FROM_STRING fromString}, it does not stop early and ignore the
   * rest.
   */
  STRING_FROM_CSTRING(
      "String", "fromCString", ts -> ts.fnType(STRING, ts.option(STRING))),

  /**
   * Function "String.fromString", of type "string &rarr; string option".
   *
   * <p>"fromString s" scans {@code s} as a sequence of printable characters,
   * converting SML escape sequences into the characters they denote. It is
   * {@code StringCvt.scanString} of {@link #STRING_SCAN scan}, so it returns as
   * many characters as it can and ignores the rest, and returns {@code NONE}
   * only if it can scan no characters at all and the string has not ended.
   */
  STRING_FROM_STRING(
      "String", "fromString", ts -> ts.fnType(STRING, ts.option(STRING))),

  /**
   * Function "String.implode", of type "char list &rarr; string".
   *
   * <p>"implode l" generates the string containing the characters in the list
   * l. This is equivalent to {@code concat (List.map str l)}. This raises
   * {@link BuiltInExn#SIZE Size} if the resulting string would have size
   * greater than maxSize.
   */
  STRING_IMPLODE(
      "String", "implode", ts -> ts.fnType(ts.listType(CHAR), STRING)),

  /**
   * Function "String.isPrefix", of type "string &rarr; string &rarr; bool".
   *
   * <p>"isPrefix s1 s2" returns true if the string s1 is a prefix of the string
   * s2. Note that the empty string is a prefix of any string, and that a string
   * is a prefix of itself.
   */
  STRING_IS_PREFIX("String", "isPrefix", ts -> ts.fnType(STRING, STRING, BOOL)),

  /**
   * Function "String.isSubstring", of type "string &rarr; string &rarr; bool".
   *
   * <p>"isSubstring s1 s2" returns true if the string s1 is a substring of the
   * string s2. Note that the empty string is a substring of any string, and
   * that a string is a substring of itself.
   */
  STRING_IS_SUBSTRING(
      "String", "isSubstring", ts -> ts.fnType(STRING, STRING, BOOL)),

  /**
   * Function "String.isSuffix", of type "string &rarr; string &rarr; bool".
   *
   * <p>"isSuffix s1 s2" returns true if the string s1 is a suffix of the string
   * s2. Note that the empty string is a suffix of any string, and that a string
   * is a suffix of itself.
   */
  STRING_IS_SUFFIX("String", "isSuffix", ts -> ts.fnType(STRING, STRING, BOOL)),

  /**
   * Function "String.map", of type "(char &rarr; char) &rarr; string &rarr;
   * string".
   *
   * <p>"map f s" applies f to each element of s from left to right, returning
   * the resulting string. It is equivalent to {@code implode(List.map f
   * (explode s))}.
   */
  STRING_MAP(
      "String", "map", ts -> ts.fnType(ts.fnType(CHAR, CHAR), STRING, STRING)),

  /**
   * Constant "String.maxSize", of type "int".
   *
   * <p>"The longest allowed size of a string".
   */
  STRING_MAX_SIZE("String", "maxSize", ts -> INT),

  /** Operator "String.^", of type "string * string &rarr; string". */
  STRING_OP_CARET(
      "String", "^", ts -> ts.fnType(ts.tupleType(STRING, STRING), STRING)),

  /** Operator "String.=", of type "string * string &rarr; bool". */
  STRING_OP_EQ(
      "String", "=", ts -> ts.fnType(ts.tupleType(STRING, STRING), BOOL)),

  /** Operator "String.&gt;=", of type "string * string &rarr; bool". */
  STRING_OP_GE(
      "String", ">=", ts -> ts.fnType(ts.tupleType(STRING, STRING), BOOL)),

  /** Operator "String.&gt;", of type "string * string &rarr; bool". */
  STRING_OP_GT(
      "String", ">", ts -> ts.fnType(ts.tupleType(STRING, STRING), BOOL)),

  /** Operator "String.&lt;=", of type "string * string &rarr; bool". */
  STRING_OP_LE(
      "String", "<=", ts -> ts.fnType(ts.tupleType(STRING, STRING), BOOL)),

  /** Operator "String.&lt;", of type "string * string &rarr; bool". */
  STRING_OP_LT(
      "String", "<", ts -> ts.fnType(ts.tupleType(STRING, STRING), BOOL)),

  /** Operator "String.&lt;&gt;", of type "string * string &rarr; bool". */
  STRING_OP_NE(
      "String", "<>", ts -> ts.fnType(ts.tupleType(STRING, STRING), BOOL)),

  /**
   * Function "String.scan" of type "(char, 'a) reader &rarr; (string, 'a)
   * reader".
   *
   * <p>"scan getc strm" scans its character source as a sequence of printable
   * characters, converting SML escape sequences into the characters they
   * denote. It does not skip leading whitespace. It returns as many characters
   * as it can, stopping when it reaches the end of the stream, a non-printing
   * character, or an improper escape sequence, and it returns the rest of the
   * stream along with them. It returns {@code NONE} if it can scan no
   * characters at all and the stream has not ended.
   *
   * <p>Unlike {@link #CHAR_SCAN}, it accepts an unescaped double-quote.
   */
  STRING_SCAN(
      "String",
      "scan",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.reader(CHAR, h.get(0)), ts.reader(STRING, h.get(0))))),

  /**
   * Function "String.size", of type "string &rarr; int".
   *
   * <p>"size s" returns |s|, the number of characters in string s.
   */
  STRING_SIZE("String", "size", true, ts -> ts.fnType(STRING, INT)),

  /**
   * Function "String.str", of type "char &rarr; string".
   *
   * <p>"str c" is the string of size one containing the character {@code c}.
   */
  STRING_STR("String", "str", ts -> ts.fnType(CHAR, STRING)),

  /**
   * Function "String.sub", of type "string * int &rarr; char".
   *
   * <p>"sub (s, i)" returns the {@code i}<sup>th</sup> character of s, counting
   * from zero. This raises {@link BuiltInExn#SUBSCRIPT Subscript} if i &lt; 0
   * or |s| &le; i.
   */
  STRING_SUB(
      "String", "sub", true, ts -> ts.fnType(ts.tupleType(STRING, INT), CHAR)),

  /**
   * Function "String.substring", of type "string * int * int &rarr; string".
   *
   * <p>"substring (s, i, j)" returns the substring s[i..i+j-1], i.e., the
   * substring of size j starting at index i. This is equivalent to extract(s,
   * i, SOME j).
   */
  STRING_SUBSTRING(
      "String",
      "substring",
      true,
      ts -> ts.fnType(ts.tupleType(STRING, INT, INT), STRING)),

  /**
   * Function "String.toCString", of type "string &rarr; string".
   *
   * <p>"toCString s" returns {@code s} with non-printable characters replaced
   * by C escape sequences. Equivalent to {@code translate Char.toCString s}.
   */
  STRING_TO_CSTRING(
      "String", "toCString", true, ts -> ts.fnType(STRING, STRING)),

  /**
   * Function "String.toString", of type "string &rarr; string".
   *
   * <p>"toString s" returns {@code s} with non-printable characters replaced by
   * SML escape sequences. Equivalent to {@code translate Char.toString s}.
   */
  STRING_TO_STRING("String", "toString", true, ts -> ts.fnType(STRING, STRING)),

  /**
   * Function "String.tokens", of type "(char &rarr; bool) &rarr; string &rarr;
   * string list".
   */
  STRING_TOKENS(
      "String",
      "tokens",
      ts -> ts.fnType(ts.fnType(CHAR, BOOL), STRING, ts.listType(STRING))),

  /**
   * Function "String.translate", of type "(char &rarr; string) &rarr; string
   * &rarr; string".
   *
   * <p>"translate f s" returns the string generated from s by mapping each
   * character in s by f. It is equivalent to {code concat(List.map f (explode
   * s))}.
   */
  STRING_TRANSLATE(
      "String",
      "translate",
      ts -> ts.fnType(ts.fnType(CHAR, STRING), STRING, STRING)),

  /** Function "Sys.clearEnv", of type "unit &rarr; unit". */
  SYS_CLEAR_ENV("Sys", "clearEnv", ts -> ts.fnType(UNIT, UNIT)),

  /**
   * Function "Sys.colorSchemes", of type "unit &rarr; {...} list". Returns the
   * built-in syntax-highlighting color schemes, each as a record whose {@code
   * name} field is the scheme name and whose remaining fields are the style of
   * each token category.
   */
  SYS_COLOR_SCHEMES(
      "Sys",
      "colorSchemes",
      ts ->
          ts.fnType(
              UNIT,
              ts.listType(
                  ts.recordType(
                      RecordType.map(
                          "comment", STRING,
                          "constant", STRING,
                          "error", STRING,
                          "identifier", STRING,
                          "keyword", STRING,
                          "name", STRING,
                          "numeric", STRING,
                          "string", STRING,
                          "symbol", STRING,
                          "typeVar", STRING))))),

  /**
   * Function "Sys.deduceColorScheme", of type "unit &rarr; string". Returns the
   * name of the color scheme in effect: the {@code colorScheme} property if it
   * names a built-in scheme, otherwise the scheme deduced from the terminal's
   * background.
   */
  SYS_DEDUCE_COLOR_SCHEME(
      "Sys", "deduceColorScheme", ts -> ts.fnType(UNIT, STRING)),

  /** Function "Sys.env", aka "env", of type "unit &rarr; string list". */
  SYS_ENV(
      "Sys",
      "env",
      ts -> ts.fnType(UNIT, ts.listType(ts.tupleType(STRING, STRING)))),

  /**
   * Value "Sys.file", aka "file", of type "{...}" (partial record).
   *
   * <p>Its value is not global; each session has a private value. This allows
   * the type to be different for each session, and reduces concern
   * thread-safety concerns.
   */
  SYS_FILE(
      "Sys",
      "file",
      ts ->
          ts.progressiveRecordType(
              ImmutableSortedMap.<String, Type>orderedBy(RecordType.ORDERING)
                  .build()),
      null,
      session -> session.file.get()),

  /**
   * Function "Sys.parseTree", of type "string &rarr; string".
   *
   * <p>{@code parseTree s} parses {@code s} as a top-level Morel statement and
   * returns a parenthesized S-expression-style dump of the resulting AST.
   * Useful for testing parser behavior (e.g. operator precedence and attribute
   * attachment) from {@code .smli} scripts.
   *
   * <p>Raises {@code Error} if the string does not parse.
   */
  SYS_PARSE_TREE("Sys", "parseTree", ts -> ts.fnType(STRING, STRING)),

  /** Function "Sys.plan", aka "plan", of type "unit &rarr; string". */
  SYS_PLAN("Sys", "plan", ts -> ts.fnType(UNIT, STRING)),

  /**
   * Function "Sys.planEx", of type "string &rarr; string".
   *
   * <p>"planEx phase" re-plans the most recently executed expression and
   * returns the Core representation at the specified phase. The phase argument
   * can be "0" (initial), "-1" (final), or a specific pass number.
   */
  SYS_PLAN_EX("Sys", "planEx", ts -> ts.fnType(STRING, STRING)),

  /**
   * Function "Sys.planOf", of type "&alpha; &rarr; string".
   *
   * <p>"planOf e" returns the plan of the expression {@code e}, which is not
   * evaluated. Unlike {@link #SYS_PLAN_EX}, which re-plans the previous
   * statement, this takes the expression itself, so a plan and the query it is
   * the plan of are one statement rather than two.
   *
   * <p>It is expanded where it is resolved, so the plan is the tree the
   * resolver built, before the rewrite passes; see {@code
   * Resolver.toCore(Ast.Apply)}.
   */
  SYS_PLAN_OF(
      "Sys",
      "planOf",
      ts -> ts.forallType(1, h -> ts.fnType(h.get(0), STRING))),

  /** Function "Sys.set", aka "set", of type "string * &alpha; &rarr; unit". */
  SYS_SET(
      "Sys",
      "set",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(STRING, h.get(0)), UNIT))),

  /** Function "Sys.show", aka "show", of type "string &rarr; string". */
  SYS_SHOW("Sys", "show", ts -> ts.fnType(STRING, STRING)),

  /**
   * Function "Sys.showAll", aka "showAll", of type "unit &rarr; (string *
   * string) list".
   */
  SYS_SHOW_ALL(
      "Sys",
      "showAll",
      ts -> ts.fnType(UNIT, ts.listType(ts.tupleType(STRING, STRING)))),

  /** Function "Sys.unset", aka "unset", of type "string &rarr; unit". */
  SYS_UNSET("Sys", "unset", ts -> ts.fnType(STRING, UNIT)),

  /**
   * Test-only aggregate "Test.bagSum", of type "&alpha; bag &rarr; &alpha;".
   * Accepts ONLY bag.
   */
  TEST_BAG_SUM(
      "Test",
      "bagSum",
      ts -> ts.forallType(1, h -> ts.fnType(h.bag(0), h.get(0)))),

  /** Function "Test.foo", of type "int &rarr; int". */
  TEST_FOO("Test", "foo", ts -> ts.fnType(INT, INT)),

  /**
   * Function "Test.highlight", of type "string &rarr; string".
   *
   * <p>{@code highlight s} tokenizes {@code s} as Morel code and returns the
   * tokens in a concise textual form, each token written as its CSS class
   * followed by its text in braces; for example, {@code highlight "val x = 1"}
   * returns {@code "kr{val} nv{x} p{=} mi{1}"}. Useful for testing the syntax
   * highlighter from {@code .smli} scripts.
   */
  TEST_HIGHLIGHT("Test", "highlight", ts -> ts.fnType(STRING, STRING)),

  /**
   * Test-only aggregate "Test.listSum", of type "&alpha; list &rarr; &alpha;".
   * Accepts ONLY list.
   */
  TEST_LIST_SUM(
      "Test",
      "listSum",
      ts -> ts.forallType(1, h -> ts.fnType(h.list(0), h.get(0)))),

  /**
   * Test-only overloaded aggregate "Test.overCount". The bag variant returns
   * {@code count}; the list variant returns {@code count + 1000}. This allows
   * tests to verify which variant was selected at runtime.
   */
  TEST_OVER_COUNT(
      "Test",
      "overCount",
      ts ->
          ts.multi(
              ts.forallType(1, h -> ts.fnType(h.bag(0), INT)),
              ts.forallType(1, h -> ts.fnType(h.list(0), INT)))),

  /**
   * Test-only aggregate "Test.overSum", overloaded with both "&alpha; bag
   * &rarr; &alpha;" and "&alpha; list &rarr; &alpha;".
   */
  TEST_OVER_SUM(
      "Test",
      "overSum",
      ts ->
          ts.multi(
              ts.forallType(1, h -> ts.fnType(h.bag(0), h.get(0))),
              ts.forallType(1, h -> ts.fnType(h.list(0), h.get(0))))),

  /**
   * Function "Test.tick", of type "&alpha; &rarr; &alpha;".
   *
   * <p>{@code tick x} returns {@code x}, and adds one to a counter that {@code
   * Test.ticks} reads. It is a function call like any other, which the
   * optimizer must neither repeat nor drop; so a test can count how many times
   * an expression is evaluated.
   *
   * <p>Raises {@code Fail} if {@code Test.zeroTicks} has not been called in
   * this session.
   */
  TEST_TICK(
      "Test",
      "tick",
      ts -> ts.forallType(1, h -> ts.fnType(h.get(0), h.get(0)))),

  /**
   * Function "Test.ticks", of type "unit &rarr; int".
   *
   * <p>Returns how many times {@code Test.tick} has been called since {@code
   * Test.zeroTicks} was last called, in this session. Raises {@code Fail} if
   * {@code Test.zeroTicks} has not been called.
   */
  TEST_TICKS("Test", "ticks", ts -> ts.fnType(UNIT, INT)),

  /**
   * Function "Test.zeroTicks", of type "unit &rarr; unit".
   *
   * <p>Sets to zero the counter that {@code Test.tick} increments and {@code
   * Test.ticks} reads. A test calls it before it counts.
   */
  TEST_ZERO_TICKS("Test", "zeroTicks", ts -> ts.fnType(UNIT, UNIT)),

  /** Function "Time.+", of type "time * time &rarr; time". */
  TIME_ADD(
      "Time",
      "+",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(ts.lookup(Eqtype.TIME), ts.lookup(Eqtype.TIME)),
              ts.lookup(Eqtype.TIME))),

  /** Function "Time.compare", of type "time * time &rarr; order". */
  TIME_COMPARE(
      "Time",
      "compare",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(ts.lookup(Eqtype.TIME), ts.lookup(Eqtype.TIME)),
              ts.order())),

  /** Function "Time.fmt", of type "int &rarr; time &rarr; string". */
  TIME_FMT(
      "Time",
      "fmt",
      ts -> ts.fnType(INT, ts.fnType(ts.lookup(Eqtype.TIME), STRING))),

  /** Function "Time.fromMicroseconds", of type "int &rarr; time". */
  TIME_FROM_MICROSECONDS(
      "Time", "fromMicroseconds", ts -> ts.fnType(INT, ts.lookup(Eqtype.TIME))),

  /** Function "Time.fromMilliseconds", of type "int &rarr; time". */
  TIME_FROM_MILLISECONDS(
      "Time", "fromMilliseconds", ts -> ts.fnType(INT, ts.lookup(Eqtype.TIME))),

  /** Function "Time.fromNanoseconds", of type "int &rarr; time". */
  TIME_FROM_NANOSECONDS(
      "Time", "fromNanoseconds", ts -> ts.fnType(INT, ts.lookup(Eqtype.TIME))),

  /** Function "Time.fromReal", of type "real &rarr; time". */
  TIME_FROM_REAL(
      "Time", "fromReal", ts -> ts.fnType(REAL, ts.lookup(Eqtype.TIME))),

  /** Function "Time.fromSeconds", of type "int &rarr; time". */
  TIME_FROM_SECONDS(
      "Time", "fromSeconds", ts -> ts.fnType(INT, ts.lookup(Eqtype.TIME))),

  /** Function "Time.fromString", of type "string &rarr; time option". */
  TIME_FROM_STRING(
      "Time",
      "fromString",
      ts -> ts.fnType(STRING, ts.option(ts.lookup(Eqtype.TIME)))),

  /** Function "Time.&gt;=", of type "time * time &rarr; bool". */
  TIME_GE(
      "Time",
      ">=",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(ts.lookup(Eqtype.TIME), ts.lookup(Eqtype.TIME)),
              BOOL)),

  /** Function "Time.&gt;", of type "time * time &rarr; bool". */
  TIME_GT(
      "Time",
      ">",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(ts.lookup(Eqtype.TIME), ts.lookup(Eqtype.TIME)),
              BOOL)),

  /** Function "Time.&lt;=", of type "time * time &rarr; bool". */
  TIME_LE(
      "Time",
      "<=",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(ts.lookup(Eqtype.TIME), ts.lookup(Eqtype.TIME)),
              BOOL)),

  /** Function "Time.&lt;", of type "time * time &rarr; bool". */
  TIME_LT(
      "Time",
      "<",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(ts.lookup(Eqtype.TIME), ts.lookup(Eqtype.TIME)),
              BOOL)),

  /** Function "Time.now", of type "unit &rarr; time". */
  TIME_NOW("Time", "now", ts -> ts.fnType(UNIT, ts.lookup(Eqtype.TIME))),

  /**
   * Function "Time.scan" of type "(char, 'a) reader &rarr; (time, 'a) reader".
   *
   * <p>"scan getc strm" reads a time from a prefix of the character stream
   * {@code strm}, after skipping initial whitespace. The time is a decimal
   * number of seconds, optionally signed with "~", "-" or "+", and with an
   * optional fractional part; the sign must be followed immediately by the
   * number, and a decimal point must be followed by at least one digit. Digits
   * beyond a nanosecond are discarded. It raises {@link BuiltInExn#TIME Time}
   * if the time is too large to be represented.
   */
  TIME_SCAN(
      "Time",
      "scan",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.reader(CHAR, h.get(0)),
                      ts.reader(ts.lookup(Eqtype.TIME), h.get(0))))),

  /** Function "Time.-", of type "time * time &rarr; time". */
  TIME_SUBTRACT(
      "Time",
      "-",
      true,
      ts ->
          ts.fnType(
              ts.tupleType(ts.lookup(Eqtype.TIME), ts.lookup(Eqtype.TIME)),
              ts.lookup(Eqtype.TIME))),

  /** Function "Time.toMicroseconds", of type "time &rarr; int". */
  TIME_TO_MICROSECONDS(
      "Time",
      "toMicroseconds",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.TIME), INT)),

  /** Function "Time.toMilliseconds", of type "time &rarr; int". */
  TIME_TO_MILLISECONDS(
      "Time",
      "toMilliseconds",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.TIME), INT)),

  /** Function "Time.toNanoseconds", of type "time &rarr; int". */
  TIME_TO_NANOSECONDS(
      "Time",
      "toNanoseconds",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.TIME), INT)),

  /** Function "Time.toReal", of type "time &rarr; real". */
  TIME_TO_REAL(
      "Time", "toReal", true, ts -> ts.fnType(ts.lookup(Eqtype.TIME), REAL)),

  /** Function "Time.toSeconds", of type "time &rarr; int". */
  TIME_TO_SECONDS(
      "Time", "toSeconds", true, ts -> ts.fnType(ts.lookup(Eqtype.TIME), INT)),

  /** Function "Time.toString", of type "time &rarr; string". */
  TIME_TO_STRING(
      "Time",
      "toString",
      true,
      ts -> ts.fnType(ts.lookup(Eqtype.TIME), STRING)),

  /** Constant "Time.zeroTime", of type "time". */
  TIME_ZERO_TIME("Time", "zeroTime", ts -> ts.lookup(Eqtype.TIME)),

  /**
   * Function "Variant.parse", of type "string &rarr; variant".
   *
   * <p>"parse s" parses a string representation into a variant.
   */
  VARIANT_PARSE(
      "Variant", "parse", ts -> ts.fnType(STRING, ts.lookup(Datatype.VARIANT))),

  /**
   * Function "Variant.print", of type "variant &rarr; string".
   *
   * <p>"print v" converts a variant to its compact string representation.
   */
  VARIANT_PRINT(
      "Variant",
      "print",
      true,
      ts -> ts.fnType(ts.lookup(Datatype.VARIANT), STRING)),

  /**
   * Function "Vector.all" of type "(&alpha; &rarr; bool) &rarr; &alpha; vector
   * &rarr; bool".
   *
   * <p>{@code all f vec} applies {@code f} to each element {@code x} of the
   * vector {@code vec}, from left to right (i.e., increasing indices), until
   * {@code f(x)} evaluates to {@code false}; it returns {@code false} if such
   * an {@code x} exists and {@code true} otherwise. It is equivalent to {@code
   * not (exists (not o f) vec))}.
   */
  VECTOR_ALL(
      "Vector",
      "all",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.fnType(h.get(0), BOOL), h.vector(0), BOOL))),

  /**
   * Function "Vector.app" of type "(&alpha; &rarr; unit) &rarr; &alpha; vector
   * &rarr; unit".
   *
   * <p>{@code app f vec} applies the function {@code f} to the elements of a
   * vector in left to right order (i.e., in order of increasing indices).
   * Equivalent to:
   *
   * <pre>
   *   {@code List.app f (foldr (fn (a,l) => a::l) [] vec)}
   * </pre>
   */
  VECTOR_APP(
      "Vector",
      "app",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.fnType(h.get(0), UNIT), h.vector(0), UNIT))),

  /**
   * Function "Vector.appi" of type "(int * &alpha; &rarr; unit) &rarr; &alpha;
   * vector &rarr; unit".
   *
   * <p>{@code appi f vec} applies the function {@code f} to the elements of a
   * vector in left to right order (i.e., in order of increasing indices). The
   * {@code appi} function is more general than {@code app}, and supplies both
   * the element and the element's index to the function {@code f}. Equivalent
   * to:
   *
   * <pre>
   *   {@code List.app f (foldri (fn (i,a,l) => (i,a)::l) [] vec)}
   * </pre>
   */
  VECTOR_APPI(
      "Vector",
      "appi",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(INT, h.get(0)), UNIT),
                      h.vector(0),
                      UNIT))),

  /**
   * Function "Vector.collate" of type "(&alpha; * &alpha; &rarr; order) &rarr;
   * &alpha; vector * &alpha; vector &rarr; order".
   *
   * <p>{@code collate f (v1, v2)} performs lexicographic comparison of the two
   * vectors using the given ordering {@code f} on elements.
   */
  VECTOR_COLLATE(
      "Vector",
      "collate",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(0)), ts.order()),
                      ts.tupleType(h.vector(0), h.vector(0)),
                      ts.order()))),

  /**
   * Function "Vector.concat" of type "&alpha; vector list &rarr; &alpha;
   * vector".
   *
   * <p>{@code concat l} returns the vector that is the concatenation of the
   * vectors in the list {@code l}. If the total length of these vectors exceeds
   * {@code maxLen}, then the {@link BuiltInExn#SIZE Size} exception is raised.
   */
  VECTOR_CONCAT(
      "Vector",
      "concat",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.listType(h.vector(0)), h.vector(0)))),

  /**
   * Function "Vector.exists" of type "(&alpha; &rarr; bool) &rarr; &alpha;
   * vector &rarr; bool".
   *
   * <p>{@code exists f vec} applies {@code f} to each element {@code x} of the
   * vector {@code vec}, from left to right (i.e., increasing indices), until
   * {@code f(x)} evaluates to {@code true}; it returns {@code true} if such an
   * {@code x} exists and {@code false} otherwise.
   */
  VECTOR_EXISTS(
      "Vector",
      "exists",
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.fnType(h.get(0), BOOL), h.vector(0), BOOL))),

  /**
   * Function "Vector.find" of type "(&alpha; &rarr; bool) &rarr; &alpha; vector
   * &rarr; &alpha; option".
   *
   * <p>{@code find f vec} applies {@code f} to each element of the vector
   * {@code vec}, from left to right (i.e., increasing indices), until a {@code
   * true} value is returned. If this occurs, the function returns the element;
   * otherwise, it returns {@code NONE}.
   */
  VECTOR_FIND(
      "Vector",
      "find",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), BOOL), h.vector(0), h.option(0)))),

  /**
   * Function "Vector.findi" of type "(int * &alpha; &rarr; bool) &rarr; &alpha;
   * vector &rarr; (int * &alpha;) option".
   *
   * <p>{@code findi f vec} applies {@code f} to each element of the vector
   * {@code vec}, from left to right (i.e., increasing indices), until a {@code
   * true} value is returned. If this occurs, the function returns the element;
   * otherwise, it return {@code NONE}. The function {@code findi} is more
   * general than {@code find}, and also supplies {@code f} with the vector
   * index of the element and, upon finding an entry satisfying the predicate,
   * returns that index with the element.
   */
  VECTOR_FINDI(
      "Vector",
      "findi",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(INT, h.get(0)), BOOL),
                      h.vector(0),
                      ts.option(ts.tupleType(INT, h.get(0)))))),

  /**
   * Function "Vector.foldl" of type "(&alpha; * &beta; &rarr; &beta;) &rarr;
   * &beta; &rarr; &alpha; vector &rarr; &beta;".
   *
   * <p>{@code foldl f init vec} folds the function {@code f} over all the
   * elements of a vector, using the value {@code init} as the initial value.
   * Applies the function {@code f} from left to right (increasing indices).
   * Equivalent to
   *
   * <pre>
   *   {@code foldli (fn (_, a, x) => f(a, x)) init vec}
   * </pre>
   */
  VECTOR_FOLDL(
      "Vector",
      "foldl",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), h.get(1)),
                      h.get(1),
                      h.vector(0),
                      h.get(1)))),

  /**
   * Function "Vector.foldli" of type "(int * &alpha; * &beta; &rarr; &beta;)
   * &rarr; &beta; &rarr; &alpha; vector &rarr; &beta;".
   *
   * <p>{@code foldli f init vec} folds the function {@code f} over all the
   * elements of a vector, using the value {@code init} as the initial value.
   * Applies the function {@code f} from left to right (increasing indices). The
   * functions {@code foldli} and {@code foldri} are more general, and supply
   * both the element and the element's index to the function f.
   */
  VECTOR_FOLDLI(
      "Vector",
      "foldli",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(
                          ts.tupleType(INT, h.get(0), h.get(1)), h.get(1)),
                      h.get(1),
                      h.vector(0),
                      h.get(1)))),

  /**
   * Function "Vector.foldr" of type "(&alpha; * &beta; &rarr; &beta;) &rarr;
   * &beta; &rarr; &alpha; vector &rarr; &beta;".
   *
   * <p>{@code foldr f init vec} folds the function {@code f} over all the
   * elements of a vector, using the value {@code init} as the initial value.
   * Applies the function {@code f} from right to left (decreasing indices).
   * Equivalent to
   *
   * <pre>
   *   {@code foldri (fn (_, a, x) => f(a, x)) init vec}
   * </pre>
   */
  VECTOR_FOLDR(
      "Vector",
      "foldr",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(h.get(0), h.get(1)), h.get(1)),
                      h.get(1),
                      h.vector(0),
                      h.get(1)))),

  /**
   * Function "Vector.foldri" of type "(int * &alpha; * &beta; &rarr; &beta;)
   * &rarr; &beta; &rarr; &alpha; vector &rarr; &beta;".
   *
   * <p>{@code foldri f init vec} folds the function {@code f} over all the
   * elements of a vector, using the value {@code init} as the initial value.
   * Applies the function {@code f} from right to left (decreasing indices). The
   * functions {@code foldli} and {@code foldri} are more general, and supply
   * both the element and the element's index to the function f.
   */
  VECTOR_FOLDRI(
      "Vector",
      "foldri",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(
                          ts.tupleType(INT, h.get(0), h.get(1)), h.get(1)),
                      h.get(1),
                      h.vector(0),
                      h.get(1)))),

  /**
   * Function "Vector.fromList" of type "&alpha; list &rarr; &alpha; vector".
   *
   * <p>{@code fromList l} creates a new vector from {@code l}, whose length is
   * {@code length l} and with the {@code i}<sup>th</sup> element of {@code l}
   * used as the {@code i}<sup>th</sup> element of the vector. If the length of
   * the list is greater than {@code maxLen}, then the {@link BuiltInExn#SIZE
   * Size} exception is raised.
   */
  VECTOR_FROM_LIST(
      "Vector",
      "fromList",
      ts -> ts.forallType(1, h -> ts.fnType(h.list(0), h.vector(0)))),

  /**
   * Function "Vector.length" of type "&alpha; vector &rarr; int".
   *
   * <p>{@code length vec} returns {@code |vec|}, the length of the vector
   * {@code vec}.
   */
  VECTOR_LENGTH(
      "Vector",
      "length",
      true,
      ts -> ts.forallType(1, h -> ts.fnType(h.vector(0), INT))),

  /**
   * Function "Vector.map" of type "(&alpha; &rarr; &beta;) &rarr; &alpha;
   * vector &rarr; &beta; vector".
   *
   * <p>{@code map f vec} produces a new vector by mapping the function {@code
   * f} from left to right over the argument vector. Equivalent to:
   *
   * <pre>
   * {@code fromList (List.map f (foldr (fn (a,l) => a::l) [] vec))}
   * </pre>
   */
  VECTOR_MAP(
      "Vector",
      "map",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(h.get(0), h.get(1)),
                      h.vector(0),
                      h.vector(1)))),

  /**
   * Function "Vector.mapi" of type "(int * &alpha; &rarr; &beta;) &rarr;
   * &alpha; vector &rarr; &beta; vector".
   *
   * <p>{@code mapi f vec} produces a new vector by mapping the function {@code
   * f} from left to right over the argument vector. The form {@code mapi} is
   * more general, and supplies {@code f} with the vector index of an element
   * along with the element. Equivalent to:
   *
   * <pre>
   * {@code fromList (List.map f (foldri (fn (i,a,l) => (i,a)::l) [] vec))}
   * </pre>
   */
  VECTOR_MAPI(
      "Vector",
      "mapi",
      ts ->
          ts.forallType(
              2,
              h ->
                  ts.fnType(
                      ts.fnType(ts.tupleType(INT, h.get(0)), h.get(1)),
                      h.vector(0),
                      h.vector(1)))),

  /**
   * Constant "Vector.maxLen" of type "int".
   *
   * <p>The maximum length of vectors supported by this implementation. Attempts
   * to create larger vectors will result in the {@link BuiltInExn#SIZE Size}
   * exception being raised.
   */
  VECTOR_MAX_LEN("Vector", "maxLen", ts -> INT),

  /**
   * Function "Vector.sub" of type "&alpha; vector * int &rarr; &alpha;".
   *
   * <p>{@code sub (vec, i)} returns the {@code i}<sup>th</sup> element of the
   * vector {@code vec}. If {@code i < 0} or {@code |vec| <= i}, then the {@link
   * BuiltInExn#SUBSCRIPT Subscript} exception is raised.
   */
  VECTOR_SUB(
      "Vector",
      "sub",
      true,
      ts ->
          ts.forallType(
              1, h -> ts.fnType(ts.tupleType(h.vector(0), INT), h.get(0)))),

  /**
   * Function "Vector.tabulate" of type "int * (int &rarr; &alpha;) &rarr;
   * &alpha; vector".
   *
   * <p>{@code tabulate (n, f)} creates a vector of {@code n} elements, where
   * the elements are defined in order of increasing index by applying {@code f}
   * to the element's index. This is equivalent to the expression:
   *
   * <pre>{@code fromList (List.tabulate (n, f))}</pre>
   *
   * <p>If {@code n < 0} or {@code maxLen < n}, then the {@link BuiltInExn#SIZE
   * Size} exception is raised.
   */
  VECTOR_TABULATE(
      "Vector",
      "tabulate",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.tupleType(INT, ts.fnType(INT, h.get(0))),
                      h.vector(0)))),

  /**
   * Function "Vector.update" of type "&alpha; vector * int * &alpha; &rarr;
   * &alpha; vector".
   *
   * <p>{@code update (vec, i, x)} returns a new vector, identical to {@code
   * vec}, except the {@code i}<sup>th</sup> element of {@code vec} is set to
   * {@code x}. If {@code i < 0} or {@code |vec| <= i}, then the {@link
   * BuiltInExn#SUBSCRIPT Subscript} exception is raised.
   */
  VECTOR_UPDATE(
      "Vector",
      "update",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.tupleType(h.vector(0), INT, h.get(0)), h.vector(0)))),

  WORD_ANDB(
      "Word", "andb", true, ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  WORD_COMPARE(
      "Word",
      "compare",
      true,
      ts -> ts.fnType(ts.tupleType(WORD, WORD), ts.order())),
  WORD_DIV("Word", "div", ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  WORD_FMT(
      "Word",
      "fmt",
      ts ->
          ts.fnType(
              ts.lookup(Datatype.STRING_CVT_RADIX), ts.fnType(WORD, STRING))),
  WORD_FROM_INT("Word", "fromInt", ts -> ts.fnType(INT, WORD)),
  WORD_FROM_LARGE("Word", "fromLarge", ts -> ts.fnType(WORD, WORD)),
  WORD_FROM_LARGE_INT("Word", "fromLargeInt", ts -> ts.fnType(INT, WORD)),
  WORD_FROM_LARGE_WORD("Word", "fromLargeWord", ts -> ts.fnType(WORD, WORD)),
  WORD_FROM_STRING(
      "Word", "fromString", ts -> ts.fnType(STRING, ts.option(WORD))),
  WORD_MAX(
      "Word", "max", true, ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  WORD_MIN(
      "Word", "min", true, ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  WORD_MOD("Word", "mod", ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  WORD_NOTB("Word", "notb", true, ts -> ts.fnType(WORD, WORD)),
  WORD_OP_GE("Word", ">=", ts -> ts.fnType(ts.tupleType(WORD, WORD), BOOL)),
  WORD_OP_GT("Word", ">", ts -> ts.fnType(ts.tupleType(WORD, WORD), BOOL)),
  WORD_OP_LE("Word", "<=", ts -> ts.fnType(ts.tupleType(WORD, WORD), BOOL)),
  WORD_OP_LT("Word", "<", ts -> ts.fnType(ts.tupleType(WORD, WORD), BOOL)),
  WORD_OP_MINUS("Word", "-", ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  WORD_OP_NEGATE("Word", "~", ts -> ts.fnType(WORD, WORD)),
  WORD_OP_PLUS("Word", "+", ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  WORD_OP_SHIFT_LEFT(
      "Word", "<<", ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  WORD_OP_SHIFT_RIGHT(
      "Word", ">>", ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  WORD_OP_SHIFT_RIGHT_ARITHMETIC(
      "Word", "~>>", ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  WORD_OP_TIMES("Word", "*", ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  WORD_ORB(
      "Word", "orb", true, ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),
  /**
   * Function "Word.scan", of type "radix &rarr; (char, &alpha;) reader &rarr;
   * (word, &alpha;) reader".
   *
   * <p>"scan radix getc strm" reads an unsigned number in the format denoted by
   * "radix" from a prefix of "strm", after skipping initial whitespace. The
   * number may start "0w", and, if hexadecimal, "0x" or "0wx".
   */
  WORD_SCAN(
      "Word",
      "scan",
      ts ->
          ts.forallType(
              1,
              h ->
                  ts.fnType(
                      ts.lookup(Datatype.STRING_CVT_RADIX),
                      ts.reader(CHAR, h.get(0)),
                      ts.reader(WORD, h.get(0))))),

  WORD_TO_INT("Word", "toInt", ts -> ts.fnType(WORD, INT)),
  WORD_TO_INT_X("Word", "toIntX", ts -> ts.fnType(WORD, INT)),
  WORD_TO_LARGE("Word", "toLarge", ts -> ts.fnType(WORD, WORD)),
  WORD_TO_LARGE_INT("Word", "toLargeInt", ts -> ts.fnType(WORD, INT)),
  WORD_TO_LARGE_INT_X("Word", "toLargeIntX", ts -> ts.fnType(WORD, INT)),
  WORD_TO_LARGE_WORD("Word", "toLargeWord", ts -> ts.fnType(WORD, WORD)),
  WORD_TO_LARGE_WORD_X("Word", "toLargeWordX", ts -> ts.fnType(WORD, WORD)),
  WORD_TO_LARGE_X("Word", "toLargeX", ts -> ts.fnType(WORD, WORD)),
  WORD_TO_STRING("Word", "toString", true, ts -> ts.fnType(WORD, STRING)),
  WORD_WORD_SIZE("Word", "wordSize", ts -> INT),
  WORD_XORB(
      "Word", "xorb", true, ts -> ts.fnType(ts.tupleType(WORD, WORD), WORD)),

  /** Internal operator "andalso", of type "bool * bool &rarr; bool". */
  Z_ANDALSO("$", "andalso", ts -> ts.fnType(ts.tupleType(BOOL, BOOL), BOOL)),

  /**
   * Internal operator that tests a checked type, of type "bool * &alpha; *
   * string * string &rarr; bool".
   *
   * <p>It takes the same arguments as {@link #Z_CHECK} but returns the result
   * of the condition rather than raising when it does not hold, so that {@code
   * asOpt} can answer NONE. It still raises {@code Constraint} if evaluating
   * the condition raised, because then the question has no answer.
   */
  Z_ATTEMPT("$", "$attempt", ts -> UNIT),

  /**
   * Internal operator that enforces a checked type, of type "bool * &alpha; *
   * string * string &rarr; &alpha;". Given the result of the type's condition,
   * the value, the type's name, and what the value is of (empty at the
   * outermost level), it returns the value, or raises {@code Constraint} if the
   * condition did not hold.
   *
   * <p>Its type cannot be derived, because the value is polymorphic and the
   * operator is never written in code.
   */
  Z_CHECK("$", "$check", ts -> UNIT),

  /**
   * Internal value "$current", of type "unit". It is used to implement the
   * {@code current} keyword and its type is not necessarily {@code unit}. This
   * enum member is mainly to provide a single definition for the name.
   */
  Z_CURRENT("$", "$current", ts -> UNIT),

  /**
   * Internal value "$elements", of type "unit". It is used to implement the
   * {@code elements} keyword and its type is not necessarily {@code unit}. This
   * enum member is mainly to provide a single definition for the name.
   */
  Z_ELEMENTS("$", "$elements", ts -> UNIT),

  /**
   * Internal type extent, e.g. "extent: bool bag" returns "bag [false, true]",
   * "extent: (int * bool) bag" returns "bag [(0, false), (0, true), (1, false),
   * (1, true), ...]".
   *
   * <p>These returns are hypothetical; except for {@code bool} and some
   * algebraic types, the extent is practically infinite. It will need to be
   * removed during planning.
   *
   * <p>Its type is "unit &rarr; &alpha; bag". It would not be possible to
   * derive the type if "extent" were used in code.
   */
  Z_EXTENT(
      "$", "extent", ts -> ts.forallType(1, h -> ts.fnType(UNIT, h.list(0)))),

  /**
   * Internal list constructor, e.g. "list (1 + 2, 3)" implements "[1 + 2, 3]".
   * It cannot be assigned a type, because the tuple is variadic.
   */
  Z_LIST("$", "list", ts -> UNIT),

  /** Internal accessor of the {@code n}th field of a record. */
  Z_NTH("$", "nth", ts -> UNIT),

  /**
   * Internal value "$ordinal", of type "int", used to implement the {@code
   * ordinal} keyword.
   */
  Z_ORDINAL("$", "$ordinal", ts -> INT),

  /** Internal operator "orelse", of type "bool * bool &rarr; bool". */
  Z_ORELSE("$", "orelse", ts -> ts.fnType(ts.tupleType(BOOL, BOOL), BOOL)),

  /**
   * Internal operator that enforces a checked type on a component of a value,
   * of type "bool * &alpha; * string * string &rarr; bool".
   *
   * <p>It takes the same arguments as {@link #Z_CHECK} but returns {@code true}
   * rather than the value, so that it can be a conjunct of the condition of the
   * value that contains it. That is what lets a message name the component that
   * failed, and quote the component rather than the whole.
   */
  Z_REQUIRE("$", "$require", ts -> UNIT),

  /**
   * Internal relational sum operator "sum", of type "decimal * decimal &rarr;
   * decimal".
   */
  Z_SUM_DECIMAL(
      "$",
      "sum:decimal",
      ts ->
          ts.fnType(
              ts.tupleType(
                  ts.lookup(Eqtype.DECIMAL), ts.lookup(Eqtype.DECIMAL)),
              ts.lookup(Eqtype.DECIMAL))),

  /** Internal relational sum operator "sum", of type "int * int &rarr; int". */
  Z_SUM_INT("$", "sum:int", ts -> ts.fnType(ts.tupleType(INT, INT), INT)),

  /**
   * Internal relational operator "sumOpt", of type "decimal list &rarr; decimal
   * option".
   */
  Z_SUM_OPT_DECIMAL(
      "$",
      "sumOpt:decimal",
      ts ->
          ts.fnType(
              ts.listType(ts.lookup(Eqtype.DECIMAL)),
              ts.option(ts.lookup(Eqtype.DECIMAL)))),

  /**
   * Internal relational operator "sumOpt", of type "int list &rarr; int
   * option".
   */
  Z_SUM_OPT_INT(
      "$", "sumOpt:int", ts -> ts.fnType(ts.listType(INT), ts.option(INT))),

  /**
   * Internal relational operator "sumOpt", of type "real list &rarr; real
   * option".
   */
  Z_SUM_OPT_REAL(
      "$", "sumOpt:real", ts -> ts.fnType(ts.listType(REAL), ts.option(REAL))),

  /**
   * Internal relational sum operator "sum", of type "real * real &rarr; real".
   */
  Z_SUM_REAL("$", "sum:real", ts -> ts.fnType(ts.tupleType(REAL, REAL), REAL)),

  /**
   * Internal implementation of the bag variant of "Test.testOverCount". Returns
   * the count of the bag.
   */
  Z_TEST_OVER_COUNT_BAG(
      "$", "testOverCount:bag", ts -> ts.fnType(ts.bagType(INT), INT)),

  /**
   * Internal implementation of the list variant of "Test.testOverCount".
   * Returns the count of the list plus 1000.
   */
  Z_TEST_OVER_COUNT_LIST(
      "$", "testOverCount:list", ts -> ts.fnType(ts.listType(INT), INT)),

  /** Internal function that constructs a datatype value. */
  Z_TY_CON("$", "tyCon", ts -> UNIT),

  /**
   * Sentinel returned by {@link net.hydromatic.morel.ast.Core.Exp#builtIn()}
   * when an expression is not a call to a built-in.
   */
  Z_VOID("$", "$void", ts -> UNIT);

  /**
   * Name of the structure (e.g. "List"), "$" for an internal built-in, or "Top"
   * for a top-level built-in that belongs to no structure.
   */
  public final String structure;

  /** Unqualified name, e.g. "map" (for "List.map") or "true". */
  public final String mlName;

  /**
   * Derives a type, in a particular type system, for this constant or function.
   */
  public final Function<TypeSystem, Type> typeFunction;

  /** Preferred argument type, if this built-in has a generic type. */
  public final @Nullable PrimitiveType preferredType;

  /** Computes a value for a particular session. */
  public final @Nullable Function<Session, Object> sessionValue;

  /**
   * True if the first parameter is named {@code self} (postfix-eligible).
   *
   * <p>When true, {@code f x} can be written {@code x.f ()}, and {@code f (x,
   * y)} can be written {@code x.f y}.
   *
   * <p>The term "method" refers to a function that is eligible for postfix
   * calls; this may be because the first parameter is called {@code self}, or
   * because it is a built-in function whose first argument matches the
   * characteristic type of its structure.
   */
  public final boolean method;

  public static final ImmutableMap<String, BuiltIn> BY_ML_NAME;

  /** Built-in functions eligible for postfix dispatch, by unqualified name. */
  public static final ImmutableMultimap<String, BuiltIn> BY_METHOD_NAME;

  public static final SortedMap<String, Structure> BY_STRUCTURE;

  /** Aliases of each built-in, by built-in. */
  private static final ImmutableListMultimap<BuiltIn, String> ALIASES;

  static {
    ImmutableMap.Builder<String, BuiltIn> byMlName = ImmutableMap.builder();
    // Use TreeMap<String, BuiltIn> for each structure member map so that
    // overloaded members (e.g. the three "Range.contains") do not cause
    // duplicate-key errors; the first occurrence wins, and is the member's
    // value. All occurrences are in the structure's overloads.
    final SortedMap<String, SortedMap<String, BuiltIn>> map = new TreeMap<>();
    final Map<String, ImmutableListMultimap.Builder<String, BuiltIn>>
        overloadMap = new TreeMap<>();
    forEachAlias(byMlName::put);
    for (BuiltIn builtIn : values()) {
      if (builtIn.structure.equals("Top")) {
        byMlName.put(builtIn.mlName, builtIn);
      } else if (builtIn.structure.equals("$")) {
        // ignore internal operators such as "list"
      } else {
        map.compute(
            builtIn.structure,
            (name, memberMap) -> {
              if (memberMap == null) {
                memberMap = new TreeMap<>();
              }
              memberMap.putIfAbsent(builtIn.mlName, builtIn);
              return memberMap;
            });
        overloadMap
            .computeIfAbsent(
                builtIn.structure, s -> ImmutableListMultimap.builder())
            .put(builtIn.mlName, builtIn);
      }
    }
    BY_ML_NAME = byMlName.build();
    final ImmutableSortedMap.Builder<String, Structure> b =
        ImmutableSortedMap.naturalOrder();
    map.forEach(
        (structure, memberMap) ->
            b.put(
                structure,
                new Structure(
                    structure,
                    memberMap,
                    requireNonNull(overloadMap.get(structure)).build())));
    BY_STRUCTURE = b.build();
    final ImmutableListMultimap.Builder<String, BuiltIn> methodBuilder =
        ImmutableListMultimap.builder();
    for (BuiltIn builtIn : values()) {
      if (builtIn.method) {
        methodBuilder.put(builtIn.mlName, builtIn);
      }
    }
    BY_METHOD_NAME = methodBuilder.build();
    final ImmutableListMultimap.Builder<BuiltIn, String> aliasBuilder =
        ImmutableListMultimap.builder();
    forEachAlias((alias, builtIn) -> aliasBuilder.put(builtIn, alias));
    ALIASES = aliasBuilder.build();
  }

  /**
   * Returns the type of "avg" or, if {@code opt}, "avgOpt": the mean of {@code
   * int} values is a {@code real}, of {@code real} values a {@code real}, of
   * {@code decimal} values a {@code decimal}, and "avgOpt" wraps it in {@code
   * option}. One variant for each element type and each kind of collection,
   * because an overload is chosen by matching the argument's type, which is a
   * list or a bag, never the internal collection type.
   */
  private static Type avgType(TypeSystem ts, boolean opt) {
    final Type decimal = ts.lookup(Eqtype.DECIMAL);
    final List<Type> types = new ArrayList<>();
    for (Type[] t :
        new Type[][] {{INT, REAL}, {REAL, REAL}, {decimal, decimal}}) {
      final Type result = opt ? ts.option(t[1]) : t[1];
      types.add(ts.fnType(ts.bag(t[0]), result));
      types.add(ts.fnType(ts.listType(t[0]), result));
    }
    return ts.multi(types);
  }

  /**
   * Returns the type of "avgSome": as {@link #avgType} for "avgOpt", but the
   * elements are options.
   */
  private static Type avgSomeType(TypeSystem ts) {
    final Type decimal = ts.lookup(Eqtype.DECIMAL);
    final List<Type> types = new ArrayList<>();
    for (Type[] t :
        new Type[][] {{INT, REAL}, {REAL, REAL}, {decimal, decimal}}) {
      final Type result = ts.option(t[1]);
      types.add(ts.fnType(ts.bag(ts.option(t[0])), result));
      types.add(ts.fnType(ts.listType(ts.option(t[0])), result));
    }
    return ts.multi(types);
  }

  /**
   * Returns the type of "stddevPop", "stddevSamp", "varPop" and "varSamp" and
   * their "Opt" and "Some" forms: the elements are {@code int}, {@code real} or
   * {@code decimal} (options, if {@code some}), and the result is a {@code
   * real} (an option, if {@code opt}). One variant for each element type and
   * each kind of collection, as in {@link #avgType}.
   */
  private static Type deviationType(TypeSystem ts, boolean opt, boolean some) {
    final Type decimal = ts.lookup(Eqtype.DECIMAL);
    final Type result = opt ? ts.option(REAL) : REAL;
    final List<Type> types = new ArrayList<>();
    for (Type t : new Type[] {INT, REAL, decimal}) {
      final Type element = some ? ts.option(t) : t;
      types.add(ts.fnType(ts.bag(element), result));
      types.add(ts.fnType(ts.listType(element), result));
    }
    return ts.multi(types);
  }

  /** Returns the type "{...}", a progressive record with no known fields. */
  private static Type progressiveUnit(TypeSystem ts) {
    return ts.progressiveRecordType(
        ImmutableSortedMap.<String, Type>orderedBy(RecordType.ORDERING)
            .build());
  }

  /**
   * Returns the type "{catalog: {...}, connection: connection}" that {@code
   * Spark.connect} returns.
   */
  private static Type connectionRecord(TypeSystem ts) {
    return ts.recordType(
        ImmutableSortedMap.<String, Type>orderedBy(RecordType.ORDERING)
            .put("catalog", progressiveUnit(ts))
            .put("connection", ts.lookup(Eqtype.CONNECTION))
            .build());
  }

  /** Returns the type "(&alpha;, &beta;) plan". */
  private static Type planType(TypeSystem ts, Type argType, Type resultType) {
    return ts.apply(ts.lookup(Eqtype.PLAN), argType, resultType);
  }

  BuiltIn(
      String structure,
      String mlName,
      Function<TypeSystem, Type> typeFunction) {
    this(structure, mlName, typeFunction, null, null, false);
  }

  BuiltIn(
      String structure,
      String mlName,
      PrimitiveType preferredType,
      Function<TypeSystem, Type> typeFunction) {
    this(structure, mlName, typeFunction, preferredType, null, false);
  }

  /** Constructor for a function (or method). */
  BuiltIn(
      String structure,
      String mlName,
      boolean method,
      Function<TypeSystem, Type> typeFunction) {
    this(structure, mlName, typeFunction, null, null, method);
  }

  BuiltIn(
      String structure,
      String mlName,
      Function<TypeSystem, Type> typeFunction,
      @Nullable PrimitiveType preferredType,
      @Nullable Function<Session, Object> sessionValue) {
    this(structure, mlName, typeFunction, preferredType, sessionValue, false);
  }

  BuiltIn(
      String structure,
      String mlName,
      Function<TypeSystem, Type> typeFunction,
      @Nullable PrimitiveType preferredType,
      @Nullable Function<Session, Object> sessionValue,
      boolean method) {
    this.structure = requireNonNull(structure, "structure");
    this.mlName = requireNonNull(mlName, "mlName");
    this.typeFunction = requireNonNull(typeFunction, "typeFunction");
    this.preferredType = preferredType;
    this.sessionValue = sessionValue;
    this.method = method;
  }

  /**
   * Calls {@code consumer} once for each top-level alias and the built-in it
   * names. An alias is an additional name (beyond {@code structure.mlName}) by
   * which a built-in is bound -- e.g. {@code hd} for {@code List.hd}, or the
   * operator forms {@code o}/{@code op o} for {@code General.o}.
   */
  public static void forEachAlias(BiConsumer<String, BuiltIn> consumer) {
    // lint: sort until '#}' where '##consumer' erase '.*,'
    consumer.accept("bag", BAG_FROM_LIST);
    consumer.accept("not", BOOL_NOT);
    consumer.accept("chr", CHAR_CHR);
    consumer.accept("ord", CHAR_ORD);
    consumer.accept("decimal", DECIMAL_DECIMAL);
    consumer.accept("before", GENERAL_BEFORE);
    consumer.accept("exnMessage", GENERAL_EXN_MESSAGE);
    consumer.accept("exnName", GENERAL_EXN_NAME);
    consumer.accept("ignore", GENERAL_IGNORE);
    consumer.accept("o", GENERAL_O);
    consumer.accept("op o", GENERAL_O);
    consumer.accept("use", INTERACT_USE);
    consumer.accept("useSilently", INTERACT_USE_SILENTLY);
    consumer.accept("app", LIST_APP);
    consumer.accept("@", LIST_AT);
    consumer.accept("op @", LIST_AT);
    consumer.accept("foldl", LIST_FOLDL);
    consumer.accept("foldr", LIST_FOLDR);
    consumer.accept("hd", LIST_HD);
    consumer.accept("length", LIST_LENGTH);
    consumer.accept("map", LIST_MAP);
    consumer.accept("nil", LIST_NIL);
    consumer.accept("null", LIST_NULL);
    consumer.accept("rev", LIST_REV);
    consumer.accept("tl", LIST_TL);
    consumer.accept("getOpt", OPTION_GET_OPT);
    consumer.accept("isSome", OPTION_IS_SOME);
    consumer.accept("valOf", OPTION_VAL_OF);
    consumer.accept("$csComplement", RANGE_CONTINUOUS_SET_COMPLEMENT);
    consumer.accept("$csContains", RANGE_CONTINUOUS_SET_CONTAINS);
    consumer.accept("$dsComplement", RANGE_DISCRETE_SET_COMPLEMENT);
    consumer.accept("$dsContains", RANGE_DISCRETE_SET_CONTAINS);
    consumer.accept("$dsRanges", RANGE_DISCRETE_SET_RANGES);
    consumer.accept("ceil", REAL_CEIL);
    consumer.accept("floor", REAL_FLOOR);
    consumer.accept("real", REAL_FROM_INT);
    consumer.accept("round", REAL_ROUND);
    consumer.accept("trunc", REAL_TRUNC);
    consumer.accept("avg", RELATIONAL_AVG);
    consumer.accept("avgOpt", RELATIONAL_AVG_OPT);
    consumer.accept("avgSome", RELATIONAL_AVG_SOME);
    consumer.accept("compare", RELATIONAL_COMPARE);
    consumer.accept("count", RELATIONAL_COUNT);
    consumer.accept("countSome", RELATIONAL_COUNT_SOME);
    consumer.accept("empty", RELATIONAL_EMPTY);
    consumer.accept("iterate", RELATIONAL_ITERATE);
    consumer.accept("max", RELATIONAL_MAX);
    consumer.accept("maxBy", RELATIONAL_MAX_BY);
    consumer.accept("maxOpt", RELATIONAL_MAX_OPT);
    consumer.accept("maxSome", RELATIONAL_MAX_SOME);
    consumer.accept("min", RELATIONAL_MIN);
    consumer.accept("minBy", RELATIONAL_MIN_BY);
    consumer.accept("minOpt", RELATIONAL_MIN_OPT);
    consumer.accept("minSome", RELATIONAL_MIN_SOME);
    consumer.accept("nonEmpty", RELATIONAL_NON_EMPTY);
    consumer.accept("only", RELATIONAL_ONLY);
    consumer.accept("stddevPop", RELATIONAL_STDDEV_POP);
    consumer.accept("stddevPopOpt", RELATIONAL_STDDEV_POP_OPT);
    consumer.accept("stddevPopSome", RELATIONAL_STDDEV_POP_SOME);
    consumer.accept("stddevSamp", RELATIONAL_STDDEV_SAMP);
    consumer.accept("stddevSampOpt", RELATIONAL_STDDEV_SAMP_OPT);
    consumer.accept("stddevSampSome", RELATIONAL_STDDEV_SAMP_SOME);
    consumer.accept("sum", RELATIONAL_SUM);
    consumer.accept("sumOpt", RELATIONAL_SUM_OPT);
    consumer.accept("sumSome", RELATIONAL_SUM_SOME);
    consumer.accept("varPop", RELATIONAL_VAR_POP);
    consumer.accept("varPopOpt", RELATIONAL_VAR_POP_OPT);
    consumer.accept("varPopSome", RELATIONAL_VAR_POP_SOME);
    consumer.accept("varSamp", RELATIONAL_VAR_SAMP);
    consumer.accept("varSampOpt", RELATIONAL_VAR_SAMP_OPT);
    consumer.accept("varSampSome", RELATIONAL_VAR_SAMP_SOME);
    consumer.accept("concat", STRING_CONCAT);
    consumer.accept("explode", STRING_EXPLODE);
    consumer.accept("fields", STRING_FIELDS);
    consumer.accept("implode", STRING_IMPLODE);
    consumer.accept("^", STRING_OP_CARET);
    consumer.accept("op ^", STRING_OP_CARET);
    consumer.accept("size", STRING_SIZE);
    consumer.accept("str", STRING_STR);
    consumer.accept("substring", STRING_SUBSTRING);
    consumer.accept("tokens", STRING_TOKENS);
    consumer.accept("env", SYS_ENV);
    consumer.accept("file", SYS_FILE);
    consumer.accept("plan", SYS_PLAN);
    consumer.accept("set", SYS_SET);
    consumer.accept("show", SYS_SHOW);
    consumer.accept("showAll", SYS_SHOW_ALL);
    consumer.accept("unset", SYS_UNSET);
    consumer.accept("vector", VECTOR_FROM_LIST);
  }

  /** Returns the top-level aliases of this built-in (may be empty). */
  public ImmutableList<String> aliases() {
    return ALIASES.get(this);
  }

  /** Calls a consumer once per value. */
  public static void forEach(
      TypeSystem typeSystem, BiConsumer<BuiltIn, Type> consumer) {
    if (SKIP) {
      return;
    }
    for (BuiltIn builtIn : values()) {
      final Type type = builtIn.typeFunction.apply(typeSystem);
      consumer.accept(builtIn, type);
    }
  }

  /** Calls a consumer once per structure. */
  public static void forEachStructure(
      TypeSystem typeSystem, BiConsumer<Structure, Type> consumer) {
    if (SKIP) {
      return;
    }
    final PairList<String, Type> nameTypes = PairList.of();
    BY_STRUCTURE
        .values()
        .forEach(
            structure -> {
              nameTypes.clear();
              structure.memberMap.forEach(
                  (name, builtIn) -> {
                    // A member with several built-ins, such as
                    // "Range.contains", is overloaded.
                    final List<BuiltIn> overloads =
                        structure.overloads.get(name);
                    nameTypes.add(
                        name,
                        overloads.size() > 1
                            ? typeSystem.multi(
                                transformEager(
                                    overloads,
                                    b -> b.typeFunction.apply(typeSystem)))
                            : builtIn.typeFunction.apply(typeSystem));
                  });
              consumer.accept(structure, typeSystem.recordType(nameTypes));
            });
  }

  /**
   * Defines built-in {@code datatype} and {@code eqtype} instances, e.g. {@code
   * option}, {@code vector}.
   */
  public static void dataTypes(TypeSystem typeSystem, List<Binding> bindings) {
    // RANGE must be registered before CONTINUOUS_SET and DISCRETE_SET, because
    // their constructors reference the range type. Pre-register it here so the
    // dependency is satisfied regardless of alphabetical enum order.
    defineType(typeSystem, bindings, Datatype.RANGE);
    for (Datatype datatype : Datatype.values()) {
      if (datatype != Datatype.RANGE) {
        defineType(typeSystem, bindings, datatype);
      }
    }
    for (Eqtype eqtype : Eqtype.values()) {
      defineType(typeSystem, bindings, eqtype);
    }
  }

  private static void defineType(
      TypeSystem ts, List<Binding> bindings, BuiltInType builtInType) {
    final List<TypeVar> tyVars = new ArrayList<>();
    for (int i = 0; i < builtInType.varCount(); i++) {
      tyVars.add(ts.typeVariable(i));
    }
    final PairList<String, Type.Key> tyCons = PairList.of();
    UnaryOperator<DataTypeHelper> transform =
        builtInType instanceof Datatype
            ? ((Datatype) builtInType).transform
            : UnaryOperator.identity();
    transform.apply(
        new DataTypeHelper() {
          @Override
          public DataTypeHelper tyCon(Constructor constructor) {
            Type.Key typeKey = constructor.typeFunction.apply(this);
            tyCons.add(constructor.constructor, typeKey);
            return this;
          }

          public Type.Key get(int i) {
            return tyVars.get(i).key();
          }
        });
    final Type type =
        ts.dataTypeScheme(
            builtInType.mlName(), tyVars, tyCons.toImmutableMap());
    final DataType dataType =
        (DataType) (type instanceof DataType ? type : ((ForallType) type).type);
    ts.setBuiltIn(builtInType);
    // Bind the constructors as values. Internal datatypes are skipped (their
    // constructors exist only for exhaustiveness checking), except 'bool',
    // whose 'true' and 'false' constructors are bound as primitive bool values.
    if (builtInType == Datatype.PSEUDO_BOOL || !builtInType.isInternal()) {
      tyCons
          .leftList()
          .forEach(
              tyConName -> bindings.add(ts.bindTyCon(dataType, tyConName)));
    }
  }

  /**
   * Returns the reverse comparison operator, R, such that "x this y" if and
   * only if "y R x".
   */
  public BuiltIn reverse() {
    switch (this) {
      case OP_EQ:
      case OP_NE:
        return this;
      case OP_GE:
        return OP_LE;
      case OP_GT:
        return OP_LT;
      case OP_LE:
        return OP_GE;
      case OP_LT:
        return OP_GT;
      case CHAR_OP_GE:
        return CHAR_OP_LE;
      case CHAR_OP_GT:
        return CHAR_OP_LT;
      case CHAR_OP_LE:
        return CHAR_OP_GE;
      case CHAR_OP_LT:
        return CHAR_OP_GT;
      default:
        throw new AssertionError("unexpected: " + this);
    }
  }

  /** Callback used when defining a datatype. */
  private interface DataTypeHelper {
    DataTypeHelper tyCon(Constructor constructor);

    Type.Key get(int i);
  }

  /** Built-in structure. */
  public static class Structure {
    public final String name;
    /**
     * Built-in for each member. For an overloaded member, the first of its
     * overloads.
     */
    public final SortedMap<String, BuiltIn> memberMap;
    /**
     * Built-ins for each member, in declaration order. A member with more than
     * one, such as "Range.contains", is overloaded: its type is a {@link
     * net.hydromatic.morel.type.MultiType}, and a call goes to the built-in
     * whose type accepts the argument.
     */
    public final ImmutableListMultimap<String, BuiltIn> overloads;

    Structure(
        String name,
        SortedMap<String, BuiltIn> memberMap,
        ImmutableListMultimap<String, BuiltIn> overloads) {
      this.name = requireNonNull(name, "name");
      this.memberMap = ImmutableSortedMap.copyOf(memberMap);
      this.overloads = requireNonNull(overloads);
    }
  }

  public void prefer(Consumer<PrimitiveType> consumer) {
    if (preferredType != null) {
      consumer.accept(preferredType);
    }
  }

  /**
   * Maps a comparison operator to its unsigned {@code Word} counterpart ({@link
   * #OP_LT} to {@link #WORD_OP_LT}, and similarly {@code <=}, {@code >}, {@code
   * >=}); returns {@code this} for any other built-in. Used to give {@code
   * word} operands unsigned comparison semantics.
   */
  public BuiltIn toWord() {
    switch (this) {
      case OP_LT:
        return WORD_OP_LT;
      case OP_LE:
        return WORD_OP_LE;
      case OP_GT:
        return WORD_OP_GT;
      case OP_GE:
        return WORD_OP_GE;
      default:
        return this;
    }
  }

  /** Built-in type. */
  public interface BuiltInType {
    String mlName();

    int varCount();

    /**
     * Whether this type is internal, that is, used only for internal purposes
     * and not available from within programs.
     *
     * <p>Internal types are named with a leading '$' so that no program can
     * write their name. (See also {@link Datatype#structure}, which is "$" for
     * internal datatypes.)
     */
    default boolean isInternal() {
      return mlName().startsWith("$");
    }

    default List<Constructor> constructors() {
      return ImmutableList.of();
    }
  }

  /**
   * Built-in datatype.
   *
   * <p>The following datatypes are non-internal:
   *
   * <pre>{@code
   * datatype descending = DESC of 'a;
   * datatype order = LESS | EQUAL | GREATER;
   * datatype option 'a = NONE | SOME of 'a;
   * }</pre>
   *
   * <p>The three internal datatypes,
   *
   * <pre>{@code
   * datatype 'a list = NIL | CONS of ('a * 'a list);
   * datatype bool = FALSE | TRUE;
   * datatype overload;
   * }</pre>
   *
   * <p>are not available from within programs but used for internal purposes.
   */
  public enum Datatype implements BuiltInType {
    // lint: sort until '##private ' where '##[A-Z]'

    CONTINUOUS_SET(
        "Range",
        "continuous_set",
        1,
        h -> h.tyCon(Constructor.CONTINUOUS_SET_CONTINUOUS_SET)),

    DATE_MONTH(
        "Date",
        "month",
        0,
        h ->
            h.tyCon(Constructor.DATE_MONTH_JAN)
                .tyCon(Constructor.DATE_MONTH_FEB)
                .tyCon(Constructor.DATE_MONTH_MAR)
                .tyCon(Constructor.DATE_MONTH_APR)
                .tyCon(Constructor.DATE_MONTH_MAY)
                .tyCon(Constructor.DATE_MONTH_JUN)
                .tyCon(Constructor.DATE_MONTH_JUL)
                .tyCon(Constructor.DATE_MONTH_AUG)
                .tyCon(Constructor.DATE_MONTH_SEP)
                .tyCon(Constructor.DATE_MONTH_OCT)
                .tyCon(Constructor.DATE_MONTH_NOV)
                .tyCon(Constructor.DATE_MONTH_DEC)),

    DATE_WEEKDAY(
        "Date",
        "weekday",
        0,
        h ->
            h.tyCon(Constructor.DATE_WEEKDAY_MON)
                .tyCon(Constructor.DATE_WEEKDAY_TUE)
                .tyCon(Constructor.DATE_WEEKDAY_WED)
                .tyCon(Constructor.DATE_WEEKDAY_THU)
                .tyCon(Constructor.DATE_WEEKDAY_FRI)
                .tyCon(Constructor.DATE_WEEKDAY_SAT)
                .tyCon(Constructor.DATE_WEEKDAY_SUN)),

    DESCENDING(
        "Relational",
        "descending",
        1,
        h -> h.tyCon(Constructor.DESCENDING_DESC)),

    DISCRETE_SET(
        "Range",
        "discrete_set",
        1,
        h -> h.tyCon(Constructor.DISCRETE_SET_DISCRETE_SET)),

    DOC("PP", "doc", 0, h -> h),

    EITHER(
        "Either",
        "either",
        2,
        h -> h.tyCon(Constructor.EITHER_INL).tyCon(Constructor.EITHER_INR)),

    EXN(
        "General",
        "exn",
        0,
        h ->
            h.tyCon(Constructor.EXN_BIND)
                .tyCon(Constructor.EXN_CHR)
                .tyCon(Constructor.EXN_CONSTRAINT)
                .tyCon(Constructor.EXN_DIV)
                .tyCon(Constructor.EXN_DOMAIN)
                .tyCon(Constructor.EXN_EMPTY)
                .tyCon(Constructor.EXN_FAIL)
                .tyCon(Constructor.EXN_MATCH)
                .tyCon(Constructor.EXN_OVERFLOW)
                .tyCon(Constructor.EXN_SIZE)
                .tyCon(Constructor.EXN_SPAN)
                .tyCon(Constructor.EXN_SUBSCRIPT)
                .tyCon(Constructor.EXN_UNEQUAL_LENGTHS)
                .tyCon(Constructor.EXN_UNORDERED)),

    OPTION(
        "Option",
        "option",
        1,
        h -> h.tyCon(Constructor.OPTION_NONE).tyCon(Constructor.OPTION_SOME)),

    ORDER(
        "General",
        "order",
        0,
        h ->
            h.tyCon(Constructor.ORDER_LESS)
                .tyCon(Constructor.ORDER_EQUAL)
                .tyCon(Constructor.ORDER_GREATER)),

    /**
     * The type of the value created by an {@code over} declaration.
     *
     * <p>After "{@code o}", {@code o} has type {@code overload}. The type
     * system will then allow subsequent {@code val inst o} declarations.
     */
    OVERLOAD("$", "$overload", 0, h -> h),

    /**
     * Analog of {@code bool} for checking that matches are exhaustive. Owns the
     * {@code false} and {@code true} type constructors.
     */
    PSEUDO_BOOL(
        "$",
        "$bool",
        0,
        h -> h.tyCon(Constructor.BOOL_FALSE).tyCon(Constructor.BOOL_TRUE)),

    /**
     * Analog of {@code list} for checking that matches are exhaustive. Owns the
     * {@code NIL} and {@code CONS} type constructors.
     */
    PSEUDO_LIST(
        "$",
        "$list",
        1,
        h -> h.tyCon(Constructor.LIST_NIL).tyCon(Constructor.LIST_CONS)),

    RANGE(
        "Range",
        "range",
        1,
        h ->
            h.tyCon(Constructor.RANGE_ALL)
                .tyCon(Constructor.RANGE_AT_LEAST)
                .tyCon(Constructor.RANGE_AT_MOST)
                .tyCon(Constructor.RANGE_CLOSED)
                .tyCon(Constructor.RANGE_CLOSED_OPEN)
                .tyCon(Constructor.RANGE_GREATER_THAN)
                .tyCon(Constructor.RANGE_LESS_THAN)
                .tyCon(Constructor.RANGE_OPEN)
                .tyCon(Constructor.RANGE_OPEN_CLOSED)
                .tyCon(Constructor.RANGE_POINT)),

    STRING_CVT_RADIX(
        "StringCvt",
        "radix",
        0,
        h ->
            h.tyCon(Constructor.STRING_CVT_RADIX_BIN)
                .tyCon(Constructor.STRING_CVT_RADIX_DEC)
                .tyCon(Constructor.STRING_CVT_RADIX_HEX)
                .tyCon(Constructor.STRING_CVT_RADIX_OCT)),

    STRING_CVT_REALFMT(
        "StringCvt",
        "realfmt",
        0,
        h ->
            h.tyCon(Constructor.STRING_CVT_REALFMT_EXACT)
                .tyCon(Constructor.STRING_CVT_REALFMT_FIX)
                .tyCon(Constructor.STRING_CVT_REALFMT_GEN)
                .tyCon(Constructor.STRING_CVT_REALFMT_SCI)),

    /**
     * Universal value representation for embedded language interoperability.
     *
     * <pre>{@code
     * datatype variant =
     *     UNIT
     *   | BOOL of bool
     *   | INT of int
     *   | REAL of real
     *   | CHAR of char
     *   | STRING of string
     *   | LIST of variant list
     *   | BAG of variant list
     *   | VECTOR of variant list
     *   | VARIANT_NONE
     *   | VARIANT_SOME of variant
     *   | RECORD of (string * variant) list
     *   | CONSTANT of string
     *   | CONSTRUCT of string * variant
     * }</pre>
     */
    VARIANT(
        "Variant",
        "variant",
        0,
        h ->
            h.tyCon(Constructor.VARIANT_UNIT)
                .tyCon(Constructor.VARIANT_BOOL)
                .tyCon(Constructor.VARIANT_INT)
                .tyCon(Constructor.VARIANT_REAL)
                .tyCon(Constructor.VARIANT_CHAR)
                .tyCon(Constructor.VARIANT_STRING)
                .tyCon(Constructor.VARIANT_LIST)
                .tyCon(Constructor.VARIANT_BAG)
                .tyCon(Constructor.VARIANT_VECTOR)
                .tyCon(Constructor.VARIANT_NONE)
                .tyCon(Constructor.VARIANT_SOME)
                .tyCon(Constructor.VARIANT_RECORD)
                .tyCon(Constructor.VARIANT_CONSTRUCT)
                .tyCon(Constructor.VARIANT_CONSTANT));

    public final String structure;
    private final String mlName;
    private final int varCount;
    private final UnaryOperator<DataTypeHelper> transform;

    Datatype(
        String structure,
        String mlName,
        int varCount,
        UnaryOperator<DataTypeHelper> transform) {
      this.structure = requireNonNull(structure, "structure");
      this.mlName = requireNonNull(mlName, "mlName");
      this.varCount = varCount;
      this.transform = requireNonNull(transform, "transform");
    }

    @Override
    public String mlName() {
      return mlName;
    }

    @Override
    public int varCount() {
      return varCount;
    }

    @Override
    public List<Constructor> constructors() {
      final ImmutableList.Builder<Constructor> list = ImmutableList.builder();
      transform.apply(
          new DataTypeHelper() {
            @Override
            public DataTypeHelper tyCon(Constructor constructor) {
              list.add(constructor);
              return this;
            }

            @Override
            public Type.Key get(int i) {
              throw new UnsupportedOperationException();
            }
          });
      return list.build();
    }
  }

  /** Built-in equality type. */
  public enum Eqtype implements BuiltInType {
    // lint: sort until '##private ' where '##[A-Z]'

    BAG("bag", 1),
    /**
     * A collection whose orderedness is not yet decided. The parameter type of
     * a built-in that works on a list and on a bag alike, such as {@code
     * Relational.count} or {@code Relational.only}: at a use it unifies with
     * whichever the argument is, and where nothing constrains it, it is read
     * back as a bag. Internal, and named so that no program can write it.
     */
    COLLECTION("$collection", 1),
    /** A connection to Spark; see the {@code Spark} structure. */
    CONNECTION("connection", 0),
    DATE("date", 0),
    DECIMAL("decimal", 0),
    LIST("list", 1),
    /**
     * A query translated for a connection; see the {@code Spark} structure. The
     * parameters are phantom: they record what the plan takes and computes, and
     * a plan holds neither.
     */
    PLAN("plan", 2),
    TIME("time", 0),
    VECTOR("vector", 1);

    private final String mlName;
    private final int varCount;

    Eqtype(String mlName, int varCount) {
      this.mlName = requireNonNull(mlName, "mlName");
      this.varCount = varCount;
    }

    @Override
    public String mlName() {
      return mlName;
    }

    @Override
    public int varCount() {
      return varCount;
    }
  }

  /** Built-in constructor of a datatype. */
  public enum Constructor {
    // lint: sort until '##public ' where '##[A-Z]'
    BOOL_FALSE(Datatype.PSEUDO_BOOL, "false"),
    BOOL_TRUE(Datatype.PSEUDO_BOOL, "true"),
    CONTINUOUS_SET_CONTINUOUS_SET(
        Datatype.CONTINUOUS_SET,
        "CONTINUOUS_SET",
        h ->
            Keys.list(
                Keys.apply(Keys.name("range"), ImmutableList.of(h.get(0))))),
    DATE_MONTH_APR(Datatype.DATE_MONTH, "Apr"),
    DATE_MONTH_AUG(Datatype.DATE_MONTH, "Aug"),
    DATE_MONTH_DEC(Datatype.DATE_MONTH, "Dec"),
    DATE_MONTH_FEB(Datatype.DATE_MONTH, "Feb"),
    DATE_MONTH_JAN(Datatype.DATE_MONTH, "Jan"),
    DATE_MONTH_JUL(Datatype.DATE_MONTH, "Jul"),
    DATE_MONTH_JUN(Datatype.DATE_MONTH, "Jun"),
    DATE_MONTH_MAR(Datatype.DATE_MONTH, "Mar"),
    DATE_MONTH_MAY(Datatype.DATE_MONTH, "May"),
    DATE_MONTH_NOV(Datatype.DATE_MONTH, "Nov"),
    DATE_MONTH_OCT(Datatype.DATE_MONTH, "Oct"),
    DATE_MONTH_SEP(Datatype.DATE_MONTH, "Sep"),
    DATE_WEEKDAY_FRI(Datatype.DATE_WEEKDAY, "Fri"),
    DATE_WEEKDAY_MON(Datatype.DATE_WEEKDAY, "Mon"),
    DATE_WEEKDAY_SAT(Datatype.DATE_WEEKDAY, "Sat"),
    DATE_WEEKDAY_SUN(Datatype.DATE_WEEKDAY, "Sun"),
    DATE_WEEKDAY_THU(Datatype.DATE_WEEKDAY, "Thu"),
    DATE_WEEKDAY_TUE(Datatype.DATE_WEEKDAY, "Tue"),
    DATE_WEEKDAY_WED(Datatype.DATE_WEEKDAY, "Wed"),
    DESCENDING_DESC(Datatype.DESCENDING, "DESC", h -> h.get(0)),
    DISCRETE_SET_DISCRETE_SET(
        Datatype.DISCRETE_SET,
        "DISCRETE_SET",
        h ->
            Keys.list(
                Keys.apply(Keys.name("range"), ImmutableList.of(h.get(0))))),
    EITHER_INL(Datatype.EITHER, "INL", h -> h.get(0)),
    EITHER_INR(Datatype.EITHER, "INR", h -> h.get(1)),
    // Built-in exceptions. Some (Date, Error, EvalOnly, Option, Time) are not
    // chained on the EXN datatype below — they are intentionally not visible
    // at top level (Date/Option/Time would clash with a structure name; Error
    // and EvalOnly are not in the standard basis). They exist here so that
    // BuiltInExn can refer to them by name.
    EXN_BIND(Datatype.EXN, "Bind"),
    EXN_CHR(Datatype.EXN, "Chr"),
    EXN_CONSTRAINT(Datatype.EXN, "Constraint"),
    EXN_DATE(Datatype.EXN, "Date"),
    EXN_DIV(Datatype.EXN, "Div"),
    EXN_DOMAIN(Datatype.EXN, "Domain"),
    EXN_EMPTY(Datatype.EXN, "Empty"),
    EXN_ERROR(Datatype.EXN, "Error"),
    EXN_EVAL_ONLY(Datatype.EXN, "EvalOnly"),
    EXN_FAIL(Datatype.EXN, "Fail", h -> STRING.key()),
    EXN_MATCH(Datatype.EXN, "Match"),
    EXN_OPTION(Datatype.EXN, "Option"),
    EXN_OVERFLOW(Datatype.EXN, "Overflow"),
    EXN_SIZE(Datatype.EXN, "Size"),
    EXN_SPAN(Datatype.EXN, "Span"),
    EXN_SPARK(
        Datatype.EXN,
        "Spark",
        h ->
            Keys.record(
                ImmutableSortedMap.<String, Type.Key>orderedBy(
                        RecordType.ORDERING)
                    .put("errorClass", STRING.key())
                    .put("message", STRING.key())
                    .build())),
    EXN_SUBSCRIPT(Datatype.EXN, "Subscript"),
    EXN_TIME(Datatype.EXN, "Time"),
    EXN_UNEQUAL_LENGTHS(Datatype.EXN, "UnequalLengths"),
    EXN_UNORDERED(Datatype.EXN, "Unordered"),
    LIST_CONS(Datatype.PSEUDO_LIST, "CONS", h -> h.get(0)),
    LIST_NIL(Datatype.PSEUDO_LIST, "NIL"),
    OPTION_NONE(Datatype.OPTION, "NONE"),
    OPTION_SOME(Datatype.OPTION, "SOME", h -> h.get(0)),
    ORDER_EQUAL(Datatype.ORDER, "EQUAL"),
    ORDER_GREATER(Datatype.ORDER, "GREATER"),
    ORDER_LESS(Datatype.ORDER, "LESS"),
    RANGE_ALL(Datatype.RANGE, "ALL"),
    RANGE_AT_LEAST(Datatype.RANGE, "AT_LEAST", h -> h.get(0)),
    RANGE_AT_MOST(Datatype.RANGE, "AT_MOST", h -> h.get(0)),
    RANGE_CLOSED(
        Datatype.RANGE,
        "CLOSED",
        h -> Keys.tuple(ImmutableList.of(h.get(0), h.get(0)))),
    RANGE_CLOSED_OPEN(
        Datatype.RANGE,
        "CLOSED_OPEN",
        h -> Keys.tuple(ImmutableList.of(h.get(0), h.get(0)))),
    RANGE_GREATER_THAN(Datatype.RANGE, "GREATER_THAN", h -> h.get(0)),
    RANGE_LESS_THAN(Datatype.RANGE, "LESS_THAN", h -> h.get(0)),
    RANGE_OPEN(
        Datatype.RANGE,
        "OPEN",
        h -> Keys.tuple(ImmutableList.of(h.get(0), h.get(0)))),
    RANGE_OPEN_CLOSED(
        Datatype.RANGE,
        "OPEN_CLOSED",
        h -> Keys.tuple(ImmutableList.of(h.get(0), h.get(0)))),
    RANGE_POINT(Datatype.RANGE, "POINT", h -> h.get(0)),
    STRING_CVT_RADIX_BIN(Datatype.STRING_CVT_RADIX, "BIN"),
    STRING_CVT_RADIX_DEC(Datatype.STRING_CVT_RADIX, "DEC"),
    STRING_CVT_RADIX_HEX(Datatype.STRING_CVT_RADIX, "HEX"),
    STRING_CVT_RADIX_OCT(Datatype.STRING_CVT_RADIX, "OCT"),
    STRING_CVT_REALFMT_EXACT(Datatype.STRING_CVT_REALFMT, "EXACT"),
    STRING_CVT_REALFMT_FIX(
        Datatype.STRING_CVT_REALFMT,
        "FIX",
        h -> Keys.apply(Keys.name("option"), ImmutableList.of(INT.key()))),
    STRING_CVT_REALFMT_GEN(
        Datatype.STRING_CVT_REALFMT,
        "GEN",
        h -> Keys.apply(Keys.name("option"), ImmutableList.of(INT.key()))),
    STRING_CVT_REALFMT_SCI(
        Datatype.STRING_CVT_REALFMT,
        "SCI",
        h -> Keys.apply(Keys.name("option"), ImmutableList.of(INT.key()))),
    VARIANT_BAG(Datatype.VARIANT, "BAG", h -> Keys.list(Keys.name("variant"))),
    VARIANT_BOOL(Datatype.VARIANT, "BOOL", h -> BOOL.key()),
    VARIANT_CHAR(Datatype.VARIANT, "CHAR", h -> CHAR.key()),
    VARIANT_CONSTANT(Datatype.VARIANT, "CONSTANT", h -> STRING.key()),
    VARIANT_CONSTRUCT(
        Datatype.VARIANT,
        "CONSTRUCT",
        h -> Keys.tuple(ImmutableList.of(STRING.key(), Keys.name("variant")))),
    VARIANT_INT(Datatype.VARIANT, "INT", h -> INT.key()),
    VARIANT_LIST(
        Datatype.VARIANT, "LIST", h -> Keys.list(Keys.name("variant"))),
    VARIANT_NONE(Datatype.VARIANT, "VARIANT_NONE"),
    VARIANT_REAL(Datatype.VARIANT, "REAL", h -> REAL.key()),
    VARIANT_RECORD(
        Datatype.VARIANT,
        "RECORD",
        h ->
            Keys.list(
                Keys.tuple(
                    ImmutableList.of(STRING.key(), Keys.name("variant"))))),
    VARIANT_SOME(Datatype.VARIANT, "VARIANT_SOME", h -> Keys.name("variant")),
    VARIANT_STRING(Datatype.VARIANT, "STRING", h -> STRING.key()),
    VARIANT_UNIT(Datatype.VARIANT, "UNIT"),
    VARIANT_VECTOR(
        Datatype.VARIANT, "VECTOR", h -> Keys.list(Keys.name("variant")));

    private static final ImmutableMap<String, Constructor> BY_ML_NAME =
        Arrays.stream(Constructor.class.getEnumConstants())
            .collect(
                ImmutableMap.toImmutableMap(
                    c -> c.constructor, c -> c, (a, b) -> a));

    /** Returns the Constructor with the given ML-level name, or null. */
    public static @Nullable Constructor forName(String name) {
      return BY_ML_NAME.get(name);
    }

    public final Datatype datatype;
    public final String constructor;
    final Function<DataTypeHelper, Type.Key> typeFunction;

    Constructor(Datatype datatype, String constructor) {
      this(datatype, constructor, h -> Keys.dummy());
    }

    Constructor(
        Datatype datatype,
        String constructor,
        Function<DataTypeHelper, Type.Key> typeFunction) {
      this.datatype = datatype;
      this.constructor = constructor;
      this.typeFunction = typeFunction;
    }
  }
}

// End BuiltIn.java
