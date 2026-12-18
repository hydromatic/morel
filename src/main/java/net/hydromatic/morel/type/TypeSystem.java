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
package net.hydromatic.morel.type;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;
import static net.hydromatic.morel.ast.CoreBuilder.core;
import static net.hydromatic.morel.util.Ord.forEachIndexed;
import static net.hydromatic.morel.util.Static.only;
import static net.hydromatic.morel.util.Static.transformEager;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSortedMap;
import com.google.common.collect.Lists;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import net.hydromatic.morel.ast.Ast;
import net.hydromatic.morel.ast.Core;
import net.hydromatic.morel.ast.Op;
import net.hydromatic.morel.ast.Pos;
import net.hydromatic.morel.compile.BuiltIn;
import net.hydromatic.morel.compile.NameGenerator;
import net.hydromatic.morel.eval.Codes;
import net.hydromatic.morel.eval.Unit;
import net.hydromatic.morel.eval.Variants;
import net.hydromatic.morel.eval.code.GeneralCodes;
import net.hydromatic.morel.type.Type.Key;
import net.hydromatic.morel.util.ComparableSingletonList;
import org.jspecify.annotations.Nullable;

/**
 * A table that contains all types in use, indexed by their description (e.g.
 * "{@code int -> int}").
 */
public class TypeSystem {
  final Map<String, Type> typeByName = new HashMap<>();
  final Map<BuiltIn.BuiltInType, Type> builtInTypes = new HashMap<>();
  final Map<Key, Type> typeByKey = new HashMap<>();

  private final Map<String, TypeCon> typeConstructorByName = new HashMap<>();

  public final NameGenerator nameGenerator = new NameGenerator();

  /**
   * Number of times that {@link TypedValue#discoverField(TypeSystem, String)}
   * has caused a type to change.
   */
  public final AtomicInteger expandCount = new AtomicInteger();

  public TypeSystem() {
    for (PrimitiveType primitiveType : PrimitiveType.values()) {
      typeByName.put(primitiveType.moniker, primitiveType);
    }
  }

  /** Creates a binding of a type constructor value. */
  public Binding bindTyCon(DataType dataType, String tyConName) {
    final Type type =
        requireNonNull(
            dataType.typeConstructors(this).get(tyConName), tyConName);
    if (type == DummyType.INSTANCE) {
      Object o = ComparableSingletonList.of(tyConName);
      if (dataType.name.equals(BuiltIn.Datatype.VARIANT.mlName())) {
        // Nullary variant constructors: create proper variant instance.
        o = Variants.fromConstructor(tyConName, Unit.INSTANCE, this, Pos.ZERO);
      }
      if (dataType.name.equals(BuiltIn.Datatype.PSEUDO_BOOL.mlName())) {
        // Boolean constructors: bind primitive values 'true' and 'false'.
        o = Boolean.parseBoolean(tyConName);
        return Binding.of(core.idPat(PrimitiveType.BOOL, tyConName, 0), o);
      }
      return Binding.of(core.idPat(dataType, tyConName, 0), Codes.constant(o));
    } else {
      final Type type2 = wrap(dataType, fnType(type, dataType));
      return Binding.of(
          core.idPat(type2, tyConName, 0),
          GeneralCodes.tyCon(dataType, tyConName));
    }
  }

  private Type wrap(DataType dataType, Type type) {
    final List<TypeVar> typeVars =
        dataType.parameterTypes.stream()
            .filter(t -> t instanceof TypeVar)
            .map(t -> (TypeVar) t)
            .collect(toImmutableList());
    return typeVars.isEmpty() ? type : forallType(typeVars.size(), type);
  }

  /**
   * Looks up a built-in type.
   *
   * <p>This is the only way to get internal built-in types (such as {@link
   * BuiltIn.Datatype#PSEUDO_BOOL}); non-internal built-in types (such as {@link
   * BuiltIn.Datatype#ORDER} and {@link BuiltIn.Datatype#OPTION}) can also be
   * retrieved by name.
   */
  public Type lookup(BuiltIn.BuiltInType builtInType) {
    final Type type = builtInTypes.get(builtInType);
    if (type == null) {
      throw new AssertionError("unknown type: " + builtInType);
    }
    return type;
  }

  /** Looks up a type by name. */
  public Type lookup(String name) {
    final Type type = typeByName.get(name);
    if (type == null) {
      throw new AssertionError("unknown type: " + name);
    }
    return type;
  }

  /** Looks up a type by name, returning null if not found. */
  public @Nullable Type lookupOpt(String name) {
    // TODO: only use this for names, e.g. 'option',
    // not monikers e.g. 'int option';
    // assert !name.contains(" ") : name;
    return typeByName.get(name);
  }

  /** Gets a type that matches a key, creating if necessary. */
  public Type typeFor(Key key) {
    Type type = typeByKey.get(key);
    if (type == null) {
      type = key.toType(this);
      typeByKey.putIfAbsent(key, type);
    }
    return type;
  }

  /** Converts a list of keys to a list of types. */
  public List<Type> typesFor(Iterable<? extends Key> keys) {
    return transformEager(keys, key -> key.toType(this));
  }

  /** Converts a map of keys to a map of types. */
  public SortedMap<String, Type> typesFor(Map<String, ? extends Key> keys) {
    final ImmutableSortedMap.Builder<String, Type> types =
        ImmutableSortedMap.orderedBy(RecordType.ORDERING);
    keys.forEach((name, key) -> types.put(name, typeFor(key)));
    return types.build();
  }

  /**
   * Creates a multi-step function type.
   *
   * <p>For example, {@code fnType(a, b, c, d)} returns the same as
   * <!-- prevent wrapping -->
   * {@code fnType(a, fnType(b, fnType(c, d)))},
   * <!-- prevent wrapping -->
   * viz <code>a &rarr; b &rarr; c &rarr; d</code>.
   */
  public Type fnType(
      Type paramType, Type type1, Type type2, Type... moreTypes) {
    final List<Type> types =
        ImmutableList.<Type>builder()
            .add(paramType)
            .add(type1)
            .add(type2)
            .add(moreTypes)
            .build();
    Type t = null;
    for (Type type : Lists.reverse(types)) {
      if (t == null) {
        t = type;
      } else {
        t = fnType(type, t);
      }
    }
    return requireNonNull(t);
  }

  /** Creates a function type. */
  public FnType fnType(Type paramType, Type resultType) {
    return (FnType) typeFor(Keys.fn(paramType.key(), resultType.key()));
  }

  /** Creates a tuple type from an array of types. */
  public TupleType tupleType(Type argType0, Type... argTypes) {
    return (TupleType) tupleType(Lists.asList(argType0, argTypes));
  }

  /** Creates a tuple type. */
  public RecordLikeType tupleType(List<? extends Type> argTypes) {
    return (RecordLikeType) typeFor(Keys.tuple(Keys.toKeys(argTypes)));
  }

  /** Creates a bag type. */
  public Type bagType(Type elementType) {
    return typeFor(
        Keys.apply(
            Keys.name(BuiltIn.Eqtype.BAG.mlName()),
            ImmutableList.of(elementType.key())));
  }

  /**
   * Creates a collection type: a list or a bag, whichever the use decides.
   *
   * @see BuiltIn.Eqtype#COLLECTION
   */
  public Type collectionType(Type elementType) {
    // The type is internal, and so can be reached only by its enum, not by
    // name.
    return apply(lookup(BuiltIn.Eqtype.COLLECTION), elementType);
  }

  /** Creates a list type. */
  public ListType listType(Type elementType) {
    return (ListType) typeFor(Keys.list(elementType.key()));
  }

  /** Creates several data types simultaneously. */
  public List<Type> dataTypes(List<Keys.DataTypeKey> keys) {
    final Map<Type.Key, DataType> dataTypeMap = new LinkedHashMap<>();
    keys.forEach(
        key -> {
          final DataType dataType = key.toType(this);
          final Key nameKey = Keys.name(dataType.name);
          typeByKey.put(nameKey, dataType);

          dataType.typeConstructors.forEach(
              (name, typeKey) ->
                  typeConstructorByName.put(
                      name, TypeCon.of(dataType, name, typeKey)));
          dataTypeMap.put(nameKey, dataType);
        });

    final ImmutableList.Builder<Type> types = ImmutableList.builder();
    dataTypeMap
        .values()
        .forEach(
            dataType -> {
              // We have just created an entry for the moniker
              // (e.g. "'a option"), so now create an entry for the name
              // (e.g. "option").
              Type t =
                  dataType.arguments.isEmpty()
                      ? dataType
                      : forallType(dataType.arguments.size(), dataType);
              typeByName.put(dataType.name, t);
              types.add(t);
            });
    return types.build();
  }

  /**
   * Creates an algebraic type.
   *
   * <p>Parameter types is empty unless this is a type scheme. For example,
   *
   * <ul>
   *   <li>{@code datatype 'a option = NONE | SOME of 'a} has parameter types
   *       and argument types {@code ['a]}, type constructors {@code [NONE:
   *       dummy, SOME: 'a]};
   *   <li>{@code int option} has empty parameter types, argument types {@code
   *       [int]}, type constructors {@code [NONE: dummy, SOME: int]};
   *   <li>{@code datatype color = RED | GREEN} has empty parameter types and
   *       argument types, type constructors {@code [RED: dummy, GREEN: dummy]}.
   * </ul>
   *
   * @param name Name (e.g. "option")
   * @param argumentTypes Argument types
   * @param tyCons Type constructors
   */
  DataType dataType(
      String name,
      ImmutableList<Type> argumentTypes,
      ImmutableMap<String, Key> tyCons) {
    final String moniker = DataType.computeMoniker(name, argumentTypes);
    final DataType dataType =
        new DataType(name, moniker, argumentTypes, tyCons);
    if (argumentTypes.isEmpty()) {
      // There are no type parameters, therefore there will be no ForallType to
      // register its type constructors, so this DataType needs to register.
      tyCons.forEach(
          (name3, typeKey) ->
              typeConstructorByName.put(
                  name3, TypeCon.of(dataType, name3, typeKey)));
    }
    return dataType;
  }

  /**
   * Conditions of checked types, compiled, by the type they constrain.
   *
   * <p>An {@link AliasType} holds its conditions as they were written, which is
   * enough to print and to key the type, but a condition can only be converted
   * to Core in the {@link net.hydromatic.morel.compile.TypeMap} of the
   * declaration that resolved it. So it is converted once, when the declaration
   * is resolved, and kept here for the bindings that later claim the type.
   */
  private final Map<Type.Key, List<Core.Exp>> checkPredicates = new HashMap<>();

  /** Records the compiled conditions of a checked type. */
  public void setCheckPredicates(Type type, List<Core.Exp> predicates) {
    checkPredicates.put(type.key(), ImmutableList.copyOf(predicates));
  }

  /**
   * Returns the compiled conditions of a checked type, or an empty list if the
   * type is unchecked.
   */
  public List<Core.Exp> checkPredicates(Type type) {
    final List<Core.Exp> predicates = checkPredicates.get(type.key());
    return predicates == null ? ImmutableList.of() : predicates;
  }

  /** Creates a type that is an alias for another type. */
  Type aliasType(
      String name, Type type, List<Type> arguments, List<Ast.Fn> checks) {
    final AliasType aliasType = new AliasType(name, type, arguments, checks);
    if (!name.isEmpty()) {
      // A checked type that is not named has no name to look up by.
      typeByName.put(name, aliasType);
      typeByKey.put(Keys.name(name), aliasType);
    }
    return aliasType;
  }

  /**
   * Returns the name under which a type is displayed once a later declaration
   * has taken over its name, following Standard ML. Two types that have been
   * displaced from the same name are both displayed this way; Standard ML does
   * not tell them apart either.
   */
  public static String shadowName(String name) {
    return "?." + name;
  }

  /**
   * Returns how to display {@code type}: its moniker, unless its name now
   * belongs to something else, in which case "?.d".
   *
   * <p>Whether a name still refers to a type can change after the type is
   * created, so this is decided when the type is displayed, as in Standard ML:
   *
   * <pre>{@code
   * datatype d = A | B;
   * A;
   * > val it = A : d
   * datatype d = C;
   * A;
   * > val it = A : ?.d
   * }</pre>
   *
   * <p>Only the type's own name is rewritten; a caller that renders a compound
   * type recurses into the parts itself.
   */
  public String displayMoniker(Type type) {
    if (type instanceof DataType) {
      final DataType dataType = (DataType) type;
      if (isDisplaced(dataType)) {
        return ParameterizedType.computeMoniker(
            shadowName(dataType.name), dataType.arguments);
      }
    }
    return type.moniker();
  }

  /**
   * Returns whether {@code dataType}'s name now refers to something else.
   *
   * <p>Compares constructors rather than identity, because an applied generic
   * such as {@code bool option} is a different object from the {@code option}
   * registered under the name, but is not displaced.
   */
  public boolean isDisplaced(DataType dataType) {
    Type type = typeByName.get(dataType.name);
    if (type == null) {
      // An internal type such as '$list' is reached only via builtInTypes, so
      // it never held the name and nothing can have taken it over.
      return false;
    }
    if (type instanceof ForallType) {
      // A generic datatype is registered as a type scheme; 'option' is
      // registered as "forall 'a. 'a option".
      type = ((ForallType) type).type;
    }
    return !(type instanceof DataType)
        || !((DataType) type)
            .typeConstructors
            .keySet()
            .equals(dataType.typeConstructors.keySet());
  }

  /**
   * Converts a regular type to an internal type. Throws if the type is not
   * known.
   */
  public void setBuiltIn(BuiltIn.BuiltInType datatype) {
    final Type type;
    if (datatype.isInternal()) {
      // Internal types can only be accessed by name.
      type = typeByName.remove(datatype.mlName());
    } else {
      // Non-internal built-in types can be accessed by name or enum.
      type = typeByName.get(datatype.mlName());
    }
    requireNonNull(type, datatype.mlName());
    builtInTypes.put(datatype, type);
  }

  /**
   * Creates a data type scheme: a datatype if there are no type arguments (e.g.
   * "{@code ordering}"), or a forall type if there are type arguments (e.g.
   * "{@code forall 'a . 'a option}").
   *
   * <p>Iteration order of the type constructors ({@code tyCons}) is
   * significant. We recommend that you use a sequenced map such as {@link
   * ImmutableMap} or {@link LinkedHashMap}.
   */
  public Type dataTypeScheme(
      String name, List<TypeVar> parameters, Map<String, Type.Key> tyCons) {
    final List<Key> keys = Keys.toKeys(parameters);
    final Keys.DataTypeKey key = Keys.datatype(name, keys, tyCons);
    return dataTypes(ImmutableList.of(key)).get(0);
  }

  /**
   * Creates a record type, or returns a scalar type if {@code argNameTypes} has
   * one entry.
   */
  public Type recordOrScalarType(
      Collection<Map.Entry<String, Type>> argNameTypes) {
    switch (argNameTypes.size()) {
      case 1:
        return only(argNameTypes).getValue();
      default:
        return recordType(argNameTypes);
    }
  }

  /**
   * Creates a record type. (Or a tuple type if the fields are named "1", "2"
   * etc.; or "unit" if the field list is empty.)
   */
  public RecordLikeType recordType(
      Collection<Map.Entry<String, Type>> argNameTypes) {
    return recordType(
        ImmutableSortedMap.copyOf(argNameTypes, RecordType.ORDERING));
  }

  /**
   * Creates a record type. (Or a tuple type if the fields are named "1", "2"
   * etc.; or "unit" if the field list is empty.)
   */
  public RecordLikeType recordType(
      SortedMap<String, ? extends Type> argNameTypes) {
    final ImmutableSortedMap<String, Type> argNameTypes2 =
        ImmutableSortedMap.copyOf(argNameTypes, RecordType.ORDERING);
    if (argNameTypes2.isEmpty()) {
      return PrimitiveType.UNIT;
    }
    if (areContiguousIntegers(argNameTypes2.keySet())
        && argNameTypes2.size() != 1) {
      return tupleType(ImmutableList.copyOf(argNameTypes2.values()));
    }
    return (RecordLikeType) typeFor(Keys.record(Keys.toKeys(argNameTypes2)));
  }

  /** Returns whether the collection is ["1", "2", ... n]. */
  public static boolean areContiguousIntegers(Iterable<String> strings) {
    int i = 1;
    for (String string : strings) {
      if (!string.equals(Integer.toString(i++))) {
        return false;
      }
    }
    return true;
  }

  /** Creates a progressive record type. */
  public ProgressiveRecordType progressiveRecordType(
      Collection<Map.Entry<String, Type>> argNameTypes) {
    return progressiveRecordType(
        ImmutableSortedMap.copyOf(argNameTypes, RecordType.ORDERING));
  }

  /** Creates a progressive record type. */
  public ProgressiveRecordType progressiveRecordType(
      SortedMap<String, Type> argNameTypes) {
    final ImmutableSortedMap<String, Type> argNameTypes2 =
        ImmutableSortedMap.copyOf(argNameTypes, RecordType.ORDERING);
    Key key = Keys.progressiveRecord(Keys.toKeys(argNameTypes2));
    return (ProgressiveRecordType) typeFor(key);
  }

  /** Creates a "forall" type. */
  public Type forallType(int typeCount, Function<ForallHelper, Type> builder) {
    final ForallHelper helper =
        new ForallHelper() {
          public TypeVar get(int i) {
            checkArgument(
                i >= 0 && i < typeCount,
                "type variable index %s out of range [0, %s)",
                i,
                typeCount);
            return typeVariable(i);
          }

          public ListType list(int i) {
            return listType(get(i));
          }

          public Type bag(int i) {
            return bagType(get(i));
          }

          public Type collection(int i) {
            return collectionType(get(i));
          }

          public Type either(int i, int j) {
            return TypeSystem.this.either(get(i), get(j));
          }

          public Type vector(int i) {
            return TypeSystem.this.vector(get(i));
          }

          public Type option(int i) {
            return TypeSystem.this.option(get(i));
          }

          public Type continuousSet(int i) {
            return TypeSystem.this.continuousSet(get(i));
          }

          public Type discreteSet(int i) {
            return TypeSystem.this.discreteSet(get(i));
          }

          public Type range(int i) {
            return TypeSystem.this.range(get(i));
          }

          public FnType predicate(int i) {
            return fnType(get(i), PrimitiveType.BOOL);
          }
        };
    final Type type = builder.apply(helper);
    return forallType(typeCount, type);
  }

  /** Creates a "for all" type. */
  public ForallType forallType(int typeCount, Type type) {
    final Key key = Keys.forall(type, typeCount);
    return (ForallType) typeFor(key);
  }

  /** Creates a qualified type (a type with overload constraints). */
  public QualifiedType qualifiedType(
      List<QualifiedType.Predicate> predicates, Type type) {
    final Key key = Keys.qualified(predicates, type);
    return (QualifiedType) typeFor(key);
  }

  /** Creates a multi-type from an array of types. */
  public MultiType multi(Type... types) {
    return multi(ImmutableList.copyOf(types));
  }

  /** Creates a multi-type. */
  public MultiType multi(List<? extends Type> types) {
    return new MultiType(ImmutableList.copyOf(types));
  }

  static StringBuilder unparseList(
      StringBuilder builder,
      Op op,
      int left,
      int right,
      Collection<? extends Type.Key> argTypes) {
    if (op == Op.COMMA && argTypes.size() != 1 && !(left == 0 && right == 0)) {
      builder.append('(');
      unparseList(builder, op, 0, 0, argTypes);
      builder.append(')');
    } else {
      forEachIndexed(
          argTypes,
          (type, i) -> {
            if (i > 0) {
              builder.append(op.padded);
            }
            unparse(
                builder,
                type,
                i == 0 ? left : op.right,
                i == argTypes.size() - 1 ? right : op.left);
          });
    }
    return builder;
  }

  static StringBuilder unparse(
      StringBuilder builder, Type.Key type, int left, int right) {
    if (type.op.wraps(left, right)) {
      builder.append("(");
      unparse(builder, type, 0, 0);
      return builder.append(")");
    } else {
      return type.describe(builder, left, right);
    }
  }

  public List<TypeVar> typeVariables(int size) {
    return new AbstractList<TypeVar>() {
      public int size() {
        return size;
      }

      public TypeVar get(int index) {
        return typeVariable(index);
      }
    };
  }

  /**
   * Removes any "forall" qualifier of a type, and renumbers the remaining type
   * variables.
   *
   * <p>Examples:
   *
   * <ul>
   *   <li>{@code forall 'a. 'a list} &rarr; {@code 'a list}
   *   <li>{@code forall 'a 'b. 'b list} &rarr; {@code 'a list}
   *   <li>{@code forall 'a 'b 'c. 'c * 'a -> {x:'a, y:'c} } &rarr; {@code 'a *
   *       'b -> {x:b, y:a'} }
   * </ul>
   */
  public Type unqualified(Type type) {
    final Type type0 = type;
    while (type instanceof ForallType) {
      type = ((ForallType) type).type;
    }
    if (type == type0) {
      return type0;
    }
    // Renumber type variables:
    //   'b list   ->  'a list
    //   ('b * 'a * 'b)  ->  ('a * 'b * 'a)
    //   ('a * 'c * 'a)  ->  ('a * 'b * 'a)
    return type.accept(
        new TypeShuttle(this) {
          final Map<Integer, TypeVar> map = new HashMap<>();

          @Override
          public Type visit(TypeVar typeVar) {
            return map.computeIfAbsent(
                typeVar.ordinal, i -> typeVariable(map.size()));
          }
        });
  }

  public @Nullable TypeCon lookupTyCon(String tyConName) {
    return typeConstructorByName.get(tyConName);
  }

  public Type apply(Type type, Type... types) {
    return apply(type, ImmutableList.copyOf(types));
  }

  public Type apply(Type type, List<Type> types) {
    if (type instanceof ForallType) {
      final ForallType forallType = (ForallType) type;
      return forallType.substitute(this, types);
    }
    if (type instanceof DataType) {
      final DataType dataType = (DataType) type;
      return dataType.substitute(this, types);
    }
    throw new AssertionError();
  }

  /** Creates a type variable. */
  public TypeVar typeVariable(int ordinal) {
    return (TypeVar) typeFor(Keys.ordinal(ordinal));
  }

  /** Returns the "descending" built-in data type. */
  public Type descending() {
    return lookup(BuiltIn.Datatype.DESCENDING);
  }

  /** Returns the "order" built-in data type. */
  public Type order() {
    return lookup(BuiltIn.Datatype.ORDER);
  }

  /**
   * Creates a "bag" type.
   *
   * <p>"bag(type)" is shorthand for "apply(lookup("bag"), type)".
   */
  public Type bag(Type type) {
    final Type bagType = lookup(BuiltIn.Eqtype.BAG);
    return apply(bagType, type);
  }

  /**
   * Creates an "either" type.
   *
   * <p>"either(type1, type2)" is shorthand for "apply(lookup("either"), type)".
   */
  public Type either(Type type1, Type type2) {
    final Type eitherType = lookup(BuiltIn.Datatype.EITHER);
    return apply(eitherType, type1, type2);
  }

  /**
   * Creates an "option" type.
   *
   * <p>"option(type)" is shorthand for "apply(lookup("option"), type)".
   */
  public Type option(Type type) {
    final Type optionType = lookup(BuiltIn.Datatype.OPTION);
    return apply(optionType, type);
  }

  /**
   * Creates a "reader" type, {@code (v, s) reader}.
   *
   * <p>{@code StringCvt.reader} is an alias, not a type of its own: {@code (v,
   * s) reader} is {@code s -> (v * s) option}, the type of a function that
   * reads one value of type {@code v} from a stream of type {@code s},
   * returning the value and the rest of the stream, or {@code NONE} at the end
   * of the stream.
   */
  public Type reader(Type valueType, Type streamType) {
    return fnType(streamType, option(tupleType(valueType, streamType)));
  }

  /**
   * Creates a "continuous_set" type.
   *
   * <p>"continuousSet(type)" is shorthand for "apply(lookup("continuous_set"),
   * type)".
   */
  public Type continuousSet(Type type) {
    final Type csType = lookup(BuiltIn.Datatype.CONTINUOUS_SET);
    return apply(csType, type);
  }

  /**
   * Creates a "discrete_set" type.
   *
   * <p>"discreteSet(type)" is shorthand for "apply(lookup("discrete_set"),
   * type)".
   */
  public Type discreteSet(Type type) {
    final Type dsType = lookup(BuiltIn.Datatype.DISCRETE_SET);
    return apply(dsType, type);
  }

  /**
   * Creates a "range" type.
   *
   * <p>"range(type)" is shorthand for "apply(lookup("range"), type)".
   */
  public Type range(Type type) {
    final Type rangeType = lookup(BuiltIn.Datatype.RANGE);
    return apply(rangeType, type);
  }

  /**
   * Creates a "vector" type.
   *
   * <p>"vector(type)" is shorthand for "apply(lookup("vector"), type)".
   */
  public Type vector(Type type) {
    final Type vectorType = lookup(BuiltIn.Eqtype.VECTOR);
    return apply(vectorType, type);
  }

  /**
   * Converts a type into a {@link ForallType} if it has free type variables.
   */
  public Type ensureClosed(Type type) {
    final VariableCollector collector = new VariableCollector();
    type.accept(collector);
    if (collector.vars.isEmpty()) {
      return type;
    }
    final List<Type> types = new ArrayList<>();
    int i = 0;
    for (TypeVar var : collector.vars) {
      while (var.ordinal >= types.size()) {
        types.add(null);
      }
      types.set(var.ordinal, typeVariable(i++));
    }
    final TypeSystem ts = this;
    return forallType(collector.vars.size(), h -> type.substitute(ts, types));
  }

  /**
   * Returns whether you can assign a value of {@code fromType} to a variable of
   * type {@code toType}.
   *
   * <p>Cases:
   *
   * <ul>
   *   <li>You can assign {@code int} to {@code int};
   *   <li>You can not assign {@code int} to {@code string};
   *   <li>You can assign {@code int} to {@code myInt} if {@code myInt} is an
   *       alias defined by {@code type myInt = int};
   *   <li>You can assign {@code {emps: {empno: int, ename: string} list, depts:
   *       {deptno: int} list} } to {@code {}} if the latter is a progressive
   *       type.
   * </ul>
   */
  public static boolean canAssign(Type fromType, Type toType) {
    while (fromType instanceof ForallType) {
      fromType = ((ForallType) fromType).type;
    }
    // A qualified type is assignment-compatible with its body: the predicates
    // are constraints on the same underlying type, not a different type.
    if (fromType instanceof QualifiedType) {
      fromType = ((QualifiedType) fromType).type;
    }
    if (toType instanceof QualifiedType) {
      final QualifiedType q = (QualifiedType) toType;
      // The value of a qualified binding is dictionary-abstracted: it has one
      // extra (curried) parameter per predicate. Strip those before comparing
      // to the body. Also accept a value that is already the plain body (the
      // milestone-1 placeholder path).
      Type f = fromType;
      for (int i = 0; i < q.predicates.size() && f instanceof FnType; i++) {
        f = ((FnType) f).resultType;
      }
      return canAssign(f, q.type) || canAssign(fromType, q.type);
    }
    return fromType.equals(toType)
        // A type that still contains a type variable is compatible with any
        // type on the other side. This arises when a generalized local binding
        // is used or inlined at a (more) concrete type (let-polymorphism): the
        // Core carries the still-polymorphic type, or an alpha-variant of it,
        // while the surrounding context is more concrete. The real type check
        // has already happened in TypeResolver.
        || hasTypeVar(fromType)
        || hasTypeVar(toType)
        || fromType instanceof RecordType && toType.isProgressive()
        || toType.containsAlias()
        || fromType instanceof ListType
            && toType instanceof ListType
            && canAssign(fromType.elementType(), toType.elementType());
  }

  /** Returns whether a type contains a {@link TypeVar}. */
  public static boolean hasTypeVar(Type type) {
    final VariableCollector collector = new VariableCollector();
    type.accept(collector);
    return !collector.vars.isEmpty();
  }

  /** Visitor that finds all {@link TypeVar} instances within a {@link Type}. */
  private static class VariableCollector extends TypeVisitor<Void> {
    final Set<TypeVar> vars = new LinkedHashSet<>();

    @Override
    public Void visit(DataType dataType) {
      // Include arguments but ignore parameters
      dataType.arguments.forEach(t -> t.accept(this));
      return null;
    }

    @Override
    public Void visit(TypeVar typeVar) {
      vars.add(typeVar);
      return super.visit(typeVar);
    }
  }

  /**
   * Provides access to type variables from within a call to {@link
   * TypeSystem#forallType(int, Function)}.
   */
  public interface ForallHelper {
    /** Creates type {@code `i}. */
    TypeVar get(int i);
    /** Creates type {@code `i bag}. */
    Type bag(int i);
    /** Creates type {@code `i $collection}. */
    Type collection(int i);
    /** Creates type {@code (`i, `j) either}. */
    Type either(int i, int j);
    /** Creates type {@code `i list}. */
    ListType list(int i);
    /** Creates type {@code `i vector}. */
    Type vector(int i);
    /** Creates type {@code `i option}. */
    Type option(int i);
    /** Creates type {@code `i continuous_set}. */
    Type continuousSet(int i);
    /** Creates type {@code `i discrete_set}. */
    Type discreteSet(int i);
    /** Creates type {@code `i range}. */
    Type range(int i);
    /** Creates type <code>`i &rarr; bool</code>. */
    FnType predicate(int i);
  }
}

// End TypeSystem.java
