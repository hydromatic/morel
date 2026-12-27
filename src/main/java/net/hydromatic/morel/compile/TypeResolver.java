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

import static com.google.common.base.Preconditions.checkArgument;
import static java.lang.String.format;
import static java.lang.String.join;
import static java.util.Collections.newSetFromMap;
import static java.util.Collections.unmodifiableMap;
import static java.util.Objects.requireNonNull;
import static net.hydromatic.morel.ast.AstBuilder.ast;
import static net.hydromatic.morel.type.RecordType.mutableMap;
import static net.hydromatic.morel.util.Ord.forEachIndexed;
import static net.hydromatic.morel.util.Pair.forEach;
import static net.hydromatic.morel.util.Static.joinQuoted;
import static net.hydromatic.morel.util.Static.last;
import static net.hydromatic.morel.util.Static.skip;
import static net.hydromatic.morel.util.Static.splitQuoted;
import static net.hydromatic.morel.util.Static.transform;
import static net.hydromatic.morel.util.Static.transformEager;
import static org.apache.calcite.util.Util.first;
import static org.apache.calcite.util.Util.intersects;

import com.google.common.base.Suppliers;
import com.google.common.collect.ImmutableCollection;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSortedMap;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.google.common.collect.Ordering;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import net.hydromatic.morel.ast.Ast;
import net.hydromatic.morel.ast.AstNode;
import net.hydromatic.morel.ast.Core;
import net.hydromatic.morel.ast.Op;
import net.hydromatic.morel.ast.Pos;
import net.hydromatic.morel.ast.Shuttle;
import net.hydromatic.morel.ast.Visitor;
import net.hydromatic.morel.eval.MorelRuntimeException;
import net.hydromatic.morel.type.AliasType;
import net.hydromatic.morel.type.Binding;
import net.hydromatic.morel.type.Binding.Kind;
import net.hydromatic.morel.type.DataType;
import net.hydromatic.morel.type.FnType;
import net.hydromatic.morel.type.ForallType;
import net.hydromatic.morel.type.Keys;
import net.hydromatic.morel.type.ListType;
import net.hydromatic.morel.type.MultiType;
import net.hydromatic.morel.type.ParameterizedType;
import net.hydromatic.morel.type.PrimitiveType;
import net.hydromatic.morel.type.QualifiedType;
import net.hydromatic.morel.type.RecordLikeType;
import net.hydromatic.morel.type.RecordType;
import net.hydromatic.morel.type.TupleType;
import net.hydromatic.morel.type.Type;
import net.hydromatic.morel.type.TypeCon;
import net.hydromatic.morel.type.TypeSystem;
import net.hydromatic.morel.type.TypeVar;
import net.hydromatic.morel.type.TypeVisitor;
import net.hydromatic.morel.type.TypedValue;
import net.hydromatic.morel.util.MapList;
import net.hydromatic.morel.util.MartelliUnifier;
import net.hydromatic.morel.util.Ord;
import net.hydromatic.morel.util.PairList;
import net.hydromatic.morel.util.Tracers;
import net.hydromatic.morel.util.TriConsumer;
import net.hydromatic.morel.util.Unifier;
import net.hydromatic.morel.util.Unifier.Action;
import net.hydromatic.morel.util.Unifier.Constraint;
import net.hydromatic.morel.util.Unifier.Failure;
import net.hydromatic.morel.util.Unifier.Result;
import net.hydromatic.morel.util.Unifier.Sequence;
import net.hydromatic.morel.util.Unifier.Substitution;
import net.hydromatic.morel.util.Unifier.SubstitutionResult;
import net.hydromatic.morel.util.Unifier.Term;
import net.hydromatic.morel.util.Unifier.TermTerm;
import net.hydromatic.morel.util.Unifier.Variable;
import org.apache.calcite.util.Holder;
import org.jspecify.annotations.Nullable;

/** Resolves all the types within an expression. */
// @SuppressWarnings("StaticPseudoFunctionalStyleMethod")
public class TypeResolver {
  private final TypeSystem typeSystem;
  private final Consumer<CompileException> warningConsumer;
  private final PairList<Ast.Group, Triple> computeStack = PairList.of();
  private final List<Consumer<Resolved>> validations = new ArrayList<>();
  private final Unifier unifier = new MartelliUnifier();
  private final List<TermVariable> terms = new ArrayList<>();
  private final Map<AstNode, Term> map = new HashMap<>();
  private final Map<Variable, Action> actionMap = new HashMap<>();
  private final PairList<Variable, PrimitiveType> preferredTypes =
      PairList.of();
  private final List<Inst> overloads = new ArrayList<>();
  private final List<Constraint> constraints = new ArrayList<>();

  /**
   * Variables that hold the result of an operator that computes a new value
   * from operands of its own type, and must therefore drop any condition they
   * carry.
   *
   * @see #eraseConstraints
   */
  private final List<Variable> erasedVariables = new ArrayList<>();

  private final Deque<AggFrame> aggregateTripleStack = new ArrayDeque<>();

  /**
   * The solve that last typed a postfix method receiver, and the number of
   * constraints it was made from ({@code -1} for no solve yet, and a null
   * substitution for one that failed). A receiver resolves the same way as long
   * as no constraint has been added, so consecutive calls share a solve.
   *
   * @see #solvedTermOperatorOf
   */
  private @Nullable Substitution receiverSubstitution;

  private int receiverSubstitutionAt = -1;

  /**
   * Datatypes encountered whose name has since been taken over by a later
   * declaration. A unifier term identifies a datatype only by name, so without
   * these the type could not be recovered from the term.
   *
   * @see TypeMap#displacedTypes
   */
  private final Map<String, Type> displacedTypes = new HashMap<>();

  /**
   * Conditions of checked types that have no name, by the name their term is
   * given.
   *
   * <p>A term identifies an alias by name, and a checked type that is not named
   * has none, so without these its conditions could not be recovered from the
   * term and would reach only the binding they were written on. The name is
   * derived from the conditions, so that two types written the same way get the
   * same name and are the same type.
   *
   * @see TypeMap#unnamedChecks
   */
  private final Map<String, List<Ast.Fn>> unnamedChecks = new HashMap<>();

  /** Environment this resolver was called with; see {@link #declExpKey}. */
  private final Environment env;

  /**
   * Types of the expressions of {@code typeof} written in type declarations.
   *
   * <p>Resolving one is a nested deduction, and the same expression is asked
   * for more than once: a datatype's constructor argument is converted twice,
   * and {@link #deduceTypeWithRetries} may deduce a declaration twice. Deducing
   * it again would be wasted, and would report any warning it produces once per
   * attempt.
   */
  private final Map<Ast.Exp, Type.Key> declExpKeys = new HashMap<>();

  /**
   * Names of user-defined functions whose first parameter is named {@code self}
   * (curried form); these can be invoked as methods.
   */
  private final Set<String> methodNames = new HashSet<>();

  /**
   * Names of user-defined functions whose first parameter is a tuple whose
   * first element is named {@code self} (tuple-splicing form); these can be
   * invoked as methods.
   */
  private final Set<String> methodTupleNames = new HashSet<>();

  /** Type variable scopes for val/fun declarations (innermost last). */
  private final Deque<Map<String, Variable>> tyVarScopes = new ArrayDeque<>();

  /**
   * Field names of expressions that a record modifier is applied to, in the
   * order they occur in the record type. Survives between attempts, which is
   * how an attempt that discovers the fields of a base hands them to the next
   * one, which can then type the record.
   *
   * @see #deduceModifiedRecordType
   */
  private final Map<Ast.Exp, List<String>> fieldNames = new IdentityHashMap<>();

  /**
   * Conditions carried by the type of an expression that a record modifier is
   * applied to, cached beside {@link #fieldNames} and learned at the same time,
   * from the same resolved term.
   */
  private final Map<Ast.Exp, List<Ast.Fn>> fieldChecks =
      new IdentityHashMap<>();

  /**
   * Fields of each record with modifiers that was typed on this attempt.
   *
   * <p>A record with modifiers has no fields of its own to read them from, and
   * one that claims the type of the record it modifies has a variable for its
   * term rather than a record term, so they cannot be read back from that
   * either. A {@code yield} step needs them, in order to bind them.
   */
  private final Map<Ast.Record, NavigableMap<String, Variable>> modifiedFields =
      new IdentityHashMap<>();

  /**
   * Records with modifiers that could not be applied on this attempt, because
   * the fields of an operand were not known. Cleared at the start of each
   * attempt; any that survives the last one is an unresolved flex record.
   *
   * @see #checkRecordModifiers
   */
  private final Set<Ast.Record> unresolvedRecords =
      newSetFromMap(new IdentityHashMap<>());

  /**
   * Environment of the declaration being deduced: the values that were declared
   * before it. A name bound above this, by a {@code fn}, {@code let}, {@code
   * case} or a query in the declaration, hides the value of the same name in
   * it.
   */
  private @Nullable TypeEnv rootTypeEnv;

  /**
   * Identifiers that refer to a variable bound in the declaration being
   * deduced, not to a value in {@link #rootTypeEnv}, each with the environment
   * that binds it. Cleared at the start of each attempt.
   */
  private final Map<Ast.Id, BindTypeEnv> localIds = new IdentityHashMap<>();

  /** Identifiers that are the function of an application, such as "abs x". */
  private final Set<Ast.Id> appliedIds =
      Collections.newSetFromMap(new IdentityHashMap<>());

  /**
   * The expression of each variable that a {@code val} in a {@code let} binds,
   * by the environment that binds it. Cleared at the start of each attempt.
   */
  private final Map<BindTypeEnv, Ast.Exp> localExps = new IdentityHashMap<>();

  /**
   * Number of times the fields of a record operand have become known. If it
   * changes during an attempt, the declaration is deduced again, and this time
   * the modifiers that needed those fields can be applied.
   */
  private int fieldsLearned;

  static final String BAG_TY_CON = BuiltIn.Eqtype.BAG.mlName();
  static final String TUPLE_TY_CON = "tuple";
  static final String ARG_TY_CON = "$arg";
  static final String OVERLOAD_TY_CON = BuiltIn.Datatype.OVERLOAD.mlName();
  static final String LIST_TY_CON = "list";

  /**
   * Internal term constructor for collections: {@code collection(element,
   * orderedness)}, where orderedness is {@link #ORDERED} (a list) or {@link
   * #UNORDERED} (a bag). Distinct from any user-facing type name.
   */
  static final String COLLECTION_TY_CON = "$collection";

  /** Orderedness atom for a list. */
  static final String ORDERED = "ordered";

  /** Orderedness atom for a bag. */
  static final String UNORDERED = "unordered";

  static final String OPTION_TY_CON = BuiltIn.Datatype.OPTION.mlName();
  static final String ALIAS_TY_CON = "$alias";
  static final String RECORD_TY_CON = "record";
  static final String FN_TY_CON = "fn";

  /** A field of this name indicates that a record type is progressive. */
  static final String PROGRESSIVE_LABEL = "z$dummy";

  /** Throws; the resolver for a caller that cannot resolve {@code typeof}. */
  private static Type.Key rejectTypeof(Ast.ExpressionType expressionType) {
    throw new CompileException(
        "'typeof' is not supported here", false, expressionType.pos());
  }

  private TypeResolver(
      TypeSystem typeSystem,
      Environment env,
      Consumer<CompileException> warningConsumer) {
    this.typeSystem = requireNonNull(typeSystem);
    this.env = requireNonNull(env);
    this.warningConsumer = requireNonNull(warningConsumer);
  }

  /** Returns a key builder that can resolve a {@code typeof}. */
  private KeyBuilder declKeyBuilder() {
    return new KeyBuilder(ImmutableMap.of(), this::declExpKey);
  }

  /**
   * Returns the key of the type of an expression written inside a type
   * declaration, or null if it has none.
   *
   * <p>A type declaration is elaborated before anything in it is deduced, so
   * there is no substitution to read {@code typeof e} from. But a name in the
   * body of a type declaration refers to the environment before the declaration
   * -- that is what {@link #displacedKey} arranges, so that {@code type t = t}
   * means "the previous t" -- so the expression cannot mention anything the
   * declaration binds. It is therefore closed with respect to the enclosing
   * environment, and its type can be deduced on its own.
   */
  private Type.Key declExpKey(Ast.ExpressionType expressionType) {
    final Ast.Exp exp = expressionType.exp;
    final Type.Key cached = declExpKeys.get(exp);
    if (cached != null) {
      return cached;
    }
    final Ast.ValDecl valDecl =
        ast.valDecl(
            exp.pos(),
            false,
            false,
            ast.valBind(exp.pos(), ast.idPat(exp.pos(), "it"), exp));
    final Resolved resolved =
        deduceType(env, valDecl, typeSystem, warningConsumer);
    // Deduction may rewrite the expression -- an 'order' step is copied, for
    // one -- and the type map is keyed by the node it produced, not the one it
    // was given. Ask the declaration it returned.
    final Ast.ValDecl valDecl2 = (Ast.ValDecl) resolved.node;
    final Type.Key key =
        requireNonNull(
            resolved.typeMap.displayedKey(valDecl2.valBinds.get(0).exp),
            "deduction gave no type for the expression of a 'typeof'");
    declExpKeys.put(exp, key);
    return key;
  }

  /** Deduces the datatype of a declaration. */
  public static Resolved deduceType(
      Environment env,
      Ast.Decl decl,
      TypeSystem typeSystem,
      Consumer<CompileException> warningConsumer) {
    final TypeResolver typeResolver =
        new TypeResolver(typeSystem, env, warningConsumer);
    final Resolved resolved =
        typeResolver.deduceTypeWithRetries(decl, typeSystem);
    typeResolver.validations.forEach(v -> v.accept(resolved));
    return resolved;
  }

  /** Converts a type AST to a type. */
  public static Type toType(Ast.Type type, TypeSystem typeSystem) {
    return typeSystem.typeFor(toTypeKey(type));
  }

  /**
   * Converts a type AST to a type, resolving {@code typeof e} with {@code
   * expKeys}.
   *
   * <p>The type of an expression is not known syntactically, so a caller that
   * knows it -- one that has a {@link TypeMap} -- must supply it. One that does
   * not calls {@link #toType(Ast.Type, TypeSystem)}, and a {@code typeof} is
   * then an error rather than a type.
   */
  public static Type toType(
      Ast.Type type,
      TypeSystem typeSystem,
      Function<Ast.ExpressionType, Type.Key> expKeys) {
    return typeSystem.typeFor(
        new KeyBuilder(ImmutableMap.of(), expKeys).toTypeKey(type));
  }

  /** Converts a type AST to a type key. */
  public static Type.Key toTypeKey(Ast.Type type) {
    return new KeyBuilder().toTypeKey(type);
  }

  /**
   * Deduces the datatype of a declaration, retrying each time a node is
   * expanded.
   */
  private Resolved deduceTypeWithRetries(Ast.Decl decl, TypeSystem typeSystem) {
    int attempt = 0;
    for (; ; ) {
      final int expandCount = typeSystem.expandCount.get();
      final int fieldsLearned0 = fieldsLearned;
      final Resolved resolved = deduceType_(decl);
      if (fieldsLearned != fieldsLearned0) {
        // A record modifier learned the fields of its base; deduce again, and
        // this time the modifier can be applied. Each attempt learns at least
        // one more, so the loop terminates.
        continue;
      }
      if (typeSystem.expandCount.get() == expandCount || attempt++ > 1) {
        return resolved;
      }
    }
  }

  /** Deduces the datatype of a declaration. */
  private Resolved deduceType_(Ast.Decl decl) {
    // Clean up from previous attempt. The terms and constraints of an earlier
    // attempt are of nodes that this attempt deduces afresh; if they stayed,
    // a constraint that an earlier attempt could not resolve (an overload
    // whose argument's type was not yet known) would stay unresolved.
    validations.clear();
    modifiedFields.clear();
    unresolvedRecords.clear();
    localIds.clear();
    localExps.clear();
    appliedIds.clear();
    terms.clear();
    map.clear();
    actionMap.clear();
    overloads.clear();
    constraints.clear();
    erasedVariables.clear();
    final int fieldsLearned0 = fieldsLearned;

    final TypeEnvHolder typeEnvs =
        new TypeEnvHolder(new EnvironmentTypeEnv(env, EmptyTypeEnv.INSTANCE));
    env.forEachType(typeSystem, typeEnvs);

    final TypeEnv typeEnv = typeEnvs.typeEnv;
    rootTypeEnv = typeEnv;
    final Ast.Decl node2 = deduceDeclType(typeEnv, decl, PairList.of());
    final boolean debug = false;
    @SuppressWarnings("ConstantConditions")
    final Tracers.ConfigurableTracer tracer =
        debug ? Tracers.printTracer(System.out) : Tracers.nullTracer();

    // Deduce types. The loop will retry, just once, if there are certain kinds
    // of errors.
    tryAgain:
    for (; ; ) {
      final List<TermTerm> termPairs = new ArrayList<>();
      terms.forEach(tv -> termPairs.add(new TermTerm(tv.term, tv.variable)));
      final Result result =
          eraseConstraints(
              unifier.unify(termPairs, actionMap, constraints, tracer));
      if (result instanceof Failure) {
        final String extra =
            ";\n"
                + " term pairs:\n"
                + join("\n", transform(terms, Object::toString));
        final Failure failure = (Failure) result;
        throw new TypeException(
            "Cannot deduce type: " + failure.reason(), decl.pos());
      }

      final TypeMap typeMap0 =
          new TypeMap(
              typeSystem,
              map,
              (Substitution) result,
              ImmutableMap.of(),
              displacedTypes,
              unnamedChecks);

      // If any value bindings have aliased types (e.g. 'myInt' rather than
      // the expanded type 'int'), populate a map with those types.
      final Map<Ast.Pat, Type> realTypes = deduceRealTypes(typeMap0, node2);

      final TypeMap typeMap =
          realTypes.isEmpty()
              ? typeMap0
              : new TypeMap(
                  typeSystem,
                  map,
                  (Substitution) result,
                  realTypes,
                  displacedTypes,
                  unnamedChecks);

      while (!preferredTypes.isEmpty()) {
        Map.Entry<Variable, PrimitiveType> x = preferredTypes.remove(0);
        final Type type =
            typeMap.termToType(
                requireNonNull(typeMap.substitution.resultMap.get(x.getKey())));
        if (type instanceof TypeVar) {
          equiv(x.getKey(), toTerm(x.getValue()));
          continue tryAgain;
        }
      }

      if (fieldsLearned != fieldsLearned0) {
        // A record modifier learned the fields of its base. The tree we have
        // just deduced still contains the record, and the checks below would
        // make nothing of it; the caller deduces the declaration again.
        return Resolved.of(env, decl, node2, typeMap);
      }

      final AtomicBoolean progressive = new AtomicBoolean();
      forEachUnresolvedField(
          node2,
          typeMap,
          apply -> {
            final Type type = safeNavTarget(typeMap.getType(apply.arg));
            if (type.isProgressive()) {
              progressive.set(true);
            }
          },
          apply -> {},
          apply -> {});
      if (progressive.get()) {
        node2.accept(
            FieldExpander.create(typeSystem, env, localIds, localExps));
      } else {
        checkNoUnresolvedFieldRefs(node2, typeMap);
        checkRecordModifiers();
      }
      checkNumericOperators(node2, typeMap);

      // Turn any overload constraint that was never resolved (its argument
      // type never became concrete) into a predicate of a qualified type.
      final List<Constraint> residualConstraints =
          result instanceof SubstitutionResult
              ? ((SubstitutionResult) result).residualConstraints
              : ImmutableList.of();
      if (!residualConstraints.isEmpty()) {
        final List<QualifiedType.Predicate> predicates = new ArrayList<>();
        for (Constraint c : residualConstraints) {
          final Type argType = typeMap.termToType(c.arg);
          final Type resultType = typeMap.termToType(requireNonNull(c.result));
          final Type predType = typeSystem.fnType(argType, resultType);
          final List<Type> candidates = new ArrayList<>();
          if (c.argResults != null) {
            c.argResults.forEach(
                (argTerm, resultTerm) ->
                    candidates.add(
                        typeSystem.fnType(
                            typeMap.termToType(argTerm),
                            typeMap.termToType(resultTerm))));
          }
          predicates.add(
              new QualifiedType.Predicate(
                  requireNonNull(c.name), predType, candidates));
        }
        typeMap.setPredicates(predicates);
      }
      return Resolved.of(env, decl, node2, typeMap);
    }
  }

  /**
   * Drops the condition on each type that reached an operator that computes a
   * new value, in the substitution unification produced.
   *
   * <p>{@code n - 1} already gave {@code int}, but only because the {@code 1}
   * is an {@code int} that the {@code nat} had to meet, and a meet takes the
   * weaker of the two. Nothing meets in {@code ~n} or in {@code n + n}, so the
   * condition flowed through {@code 'a * 'a -> 'a} and {@code s + s} claimed a
   * type it had just broken. What decides is the operator, not the operands:
   * such an operator computes a value that has not been shown to satisfy the
   * condition, so the condition is dropped whatever it was applied to.
   *
   * <p>The type is weakened throughout the substitution, as a meet is: a
   * checked type is only as strong as what it abbreviates once it has reached
   * such an operator, so {@code fun dbl (n: small) = n + n} has type {@code int
   * -> int}, exactly as {@code fun sub (n: nat) = n - 1} does. The parameter is
   * still checked -- a check reads the annotation the user wrote, not the type
   * inference deduced.
   */
  private Result eraseConstraints(Result result) {
    if (erasedVariables.isEmpty() || !(result instanceof SubstitutionResult)) {
      return result;
    }
    final SubstitutionResult substitutionResult = (SubstitutionResult) result;
    final Substitution resolved = substitutionResult.resolve();
    final Map<Term, Term> weakened = new LinkedHashMap<>();
    for (Variable variable : erasedVariables) {
      final Term term = resolved.resultMap.get(variable);
      if (term != null) {
        final Term term2 = unaliasTerm(term);
        if (term2 != term) {
          weakened.put(term, term2);
        }
      }
    }
    if (weakened.isEmpty()) {
      return result;
    }
    return SubstitutionResult.create(
        Maps.transformValues(
            resolved.resultMap, term -> Unifier.weaken(term, weakened)),
        substitutionResult.residualConstraints);
  }

  /**
   * SML overload class {@code num}: types of {@code +}, {@code -}, {@code *},
   * {@code ~}.
   */
  private static final EnumSet<PrimitiveType> NUM =
      EnumSet.of(PrimitiveType.INT, PrimitiveType.REAL, PrimitiveType.WORD);

  /** SML overload class {@code realint}: types of {@code abs}. */
  private static final EnumSet<PrimitiveType> REALINT =
      EnumSet.of(PrimitiveType.INT, PrimitiveType.REAL);

  /** SML overload class {@code wordint}: types of {@code div}, {@code mod}. */
  private static final EnumSet<PrimitiveType> WORDINT =
      EnumSet.of(PrimitiveType.INT, PrimitiveType.WORD);

  /** SML overload class {@code real}: types of {@code /}. */
  private static final EnumSet<PrimitiveType> REAL =
      EnumSet.of(PrimitiveType.REAL);

  /**
   * Returns the set of primitive types for which an overloaded numeric operator
   * is defined.
   */
  private static EnumSet<PrimitiveType> overloadDomain(BuiltIn builtIn) {
    switch (builtIn) {
      case OP_DIV:
      case OP_MOD:
        return WORDINT;
      case ABS:
        return REALINT;
      case OP_DIVIDE:
        return REAL;
      default: // OP_PLUS, OP_MINUS, OP_TIMES, OP_NEGATE
        return NUM;
    }
  }

  /**
   * Returns whether an overloaded numeric operator is defined for a type.
   * Besides the primitive types in its overload class (see {@link
   * #overloadDomain}), every operator except {@code div} and {@code mod} is
   * defined for {@code decimal}.
   */
  private static boolean isInOverloadDomain(BuiltIn builtIn, Type type) {
    if (type instanceof PrimitiveType) {
      return overloadDomain(builtIn).contains(type);
    }
    return type instanceof DataType
        && ((DataType) type).name.equals("decimal")
        && isDefinedForDecimal(builtIn);
  }

  /** Returns whether an overloaded numeric operator is defined for decimal. */
  private static boolean isDefinedForDecimal(BuiltIn builtIn) {
    return builtIn != BuiltIn.OP_DIV && builtIn != BuiltIn.OP_MOD;
  }

  /**
   * Checks that arithmetic operators ({@code +}, {@code -}, {@code *}, {@code
   * /}, {@code ~}, {@code abs}, {@code div}, {@code mod}) are applied to
   * operands of a type for which they are defined (see {@link
   * #isInOverloadDomain}). Throws a positioned {@link TypeException} otherwise,
   * e.g. for "true + true".
   */
  private static void checkNumericOperators(Ast.Decl decl, TypeMap typeMap) {
    decl.accept(
        new Visitor() {
          @Override
          protected void visit(Ast.Apply apply) {
            if (apply.fn instanceof Ast.Id) {
              final String name = ((Ast.Id) apply.fn).name;
              final BuiltIn builtIn = BuiltIn.BY_ML_NAME.get(name);
              if (builtIn != null && builtIn.preferredType != null) {
                final Type type = typeMap.getType(apply);
                if (!(type instanceof TypeVar)
                    && !isInOverloadDomain(builtIn, type)) {
                  final String opName =
                      name.startsWith("op ") ? name.substring(3) : name;
                  throw new TypeException(
                      "operator '"
                          + opName
                          + "' is not defined for type '"
                          + type
                          + "'",
                      apply.pos());
                }
              }
            }
            super.visit(apply);
          }
        });
  }

  /**
   * Checks that every record with modifiers had them applied. One that did not
   * is a record whose base's fields never became known, for the same reason
   * that the argument of "#f" must be known.
   */
  private void checkRecordModifiers() {
    for (Ast.Record record : unresolvedRecords) {
      final SortedSet<String> labels = new TreeSet<>();
      record.modifiers.forEach(modifier -> modifier.forEachLabel(labels::add));
      throw new TypeException(
          "unresolved flex record (can't tell what fields there are"
              + (labels.isEmpty()
                  ? ""
                  : " besides "
                      + labels.stream()
                          .map(label -> "#" + label)
                          .collect(Collectors.joining(", ")))
              + ")",
          requireNonNull(record.base).pos());
    }
  }

  /**
   * Checks that there are no field references "x.y" or "#y x" where "x" has an
   * unresolved type. Throws if there are unresolved field references.
   */
  private static void checkNoUnresolvedFieldRefs(
      Ast.Decl decl, TypeMap typeMap) {
    forEachUnresolvedField(
        decl,
        typeMap,
        apply -> {
          throw new TypeException(
              "unresolved flex record (can't tell "
                  + "what fields there are besides "
                  + apply.fn
                  + ")",
              apply.arg.pos());
        },
        apply -> {
          throw new TypeException(
              "reference to field "
                  + ((Ast.RecordSelector) apply.fn).name
                  + " of non-record type "
                  + typeMap.getType(apply.arg),
              apply.arg.pos());
        },
        apply -> {
          throw new TypeException(
              "no field '"
                  + ((Ast.RecordSelector) apply.fn).name
                  + "' in type '"
                  + typeMap.getType(apply.arg)
                  + "'",
              apply.fn.pos());
        });
  }

  private static void forEachUnresolvedField(
      Ast.Decl decl,
      TypeMap typeMap,
      Consumer<Ast.Apply> variableConsumer,
      Consumer<Ast.Apply> notRecordTypeConsumer,
      Consumer<Ast.Apply> noFieldConsumer) {
    decl.accept(
        new Visitor() {
          @Override
          protected void visit(Ast.Apply apply) {
            if (apply.fn.op == Op.RECORD_SELECTOR) {
              final Ast.RecordSelector recordSelector =
                  (Ast.RecordSelector) apply.fn;
              if (typeMap.typeIsVariable(apply.arg)) {
                variableConsumer.accept(apply);
              } else if (recordSelector.safe) {
                if (safeNavTarget(typeMap.getType(apply.arg)).isProgressive()) {
                  // "r?.f", where "r" is an option of a progressive record
                  // (say a table on the right of a left join) whose fields
                  // are not known yet.
                  variableConsumer.accept(apply);
                } else {
                  checkSafeNav(apply, recordSelector, typeMap);
                }
              } else {
                final Collection<String> fieldNames =
                    typeMap.typeFieldNames(apply.arg);
                if (fieldNames == null) {
                  notRecordTypeConsumer.accept(apply);
                } else {
                  if (!fieldNames.contains(recordSelector.name)) {
                    // "#f r" is valid if "r" is a record type with a field "f"
                    noFieldConsumer.accept(apply);
                  }
                }
              }
            }
            super.visit(apply);
          }
        });
  }

  /**
   * Checks a resolved safe-navigation selector {@code e?.f}: the receiver must
   * be a record wrapped in one or more functor layers (option or list), and the
   * record must contain field {@code f}. Throws {@link TypeException} with a
   * positioned message otherwise.
   */
  private static void checkSafeNav(
      Ast.Apply apply, Ast.RecordSelector recordSelector, TypeMap typeMap) {
    final Type argType = typeMap.getType(apply.arg);
    Type type = argType;
    boolean tunneled = false;
    for (Type element; (element = safeNavElement(type)) != null; ) {
      type = element;
      tunneled = true;
    }
    if (!tunneled) {
      throw new TypeException(
          "'?.' applied to non-functor type "
              + argType
              + " (expected option or list)",
          apply.arg.pos());
    }
    if (type.op() != Op.RECORD_TYPE && type.op() != Op.TUPLE_TYPE) {
      throw new TypeException(
          "reference to field "
              + recordSelector.name
              + " of non-record type "
              + type,
          apply.arg.pos());
    }
    final RecordLikeType recordType = (RecordLikeType) type;
    if (!recordType.argNameTypes().containsKey(recordSelector.name)) {
      throw new TypeException(
          "no field '" + recordSelector.name + "' in type '" + type + "'",
          apply.fn.pos());
    }
  }

  /**
   * Returns the type that {@code ?.} reads a field of, given the type of its
   * receiver: the element type, through any number of option and list layers.
   */
  private static Type safeNavTarget(Type type) {
    for (Type element; (element = safeNavElement(type)) != null; ) {
      type = element;
    }
    return type;
  }

  /**
   * If {@code type} is a safe-navigation functor (option or list), returns its
   * element type; otherwise returns null.
   */
  private static @Nullable Type safeNavElement(Type type) {
    if (type instanceof ListType) {
      return type.elementType();
    }
    if (type.op() == Op.DATA_TYPE
        && isSafeNavFunctor(((DataType) type).name())) {
      return ((DataType) type).arguments.get(0);
    }
    return null;
  }

  /**
   * Creates a map that contains any patterns whose inferred type should be a
   * type alias.
   *
   * <p>For example, suppose that {@code myInt} has been declared as an alias
   * for {@code int}. Type inference will have expanded all occurrences of
   * {@code myInt} to {@code int}. But value bindings annotated with {@code
   * myInt}, or expressions whose deduced type is {@code myInt}, should result
   * in bindings of type {@code myInt} rather than {@code int}.
   *
   * <p>In the following, the declarations of {@code i}, {@code j}, {@code k}
   * and {@code list} are simple enough to contain {@code myInt}; only {@code l}
   * is not simple enough, and so it is inferred to be of type {@code int}.
   *
   * <pre>{@code
   * type myInt = int;
   * > type myInt = int
   * val i: myInt = 1;
   * > val i = 1 : myInt
   * val j = 2: myInt;
   * > val j = 2 : myInt
   * val k = i;
   * > val k = 1 : myInt
   * val l = i + 3;
   * > val l = 4 : int
   * val list = [i];
   * > val list = [1] : myInt list
   * }</pre>
   */
  Map<Ast.Pat, Type> deduceRealTypes(TypeMap typeMap, Ast.Decl decl) {
    final Map<Ast.Pat, Type> realTypes = new LinkedHashMap<>();
    if (decl instanceof Ast.ValDecl) {
      final BiConsumer<Ast.Pat, Type> consumer =
          (pat, realType) -> {
            // A pattern whose annotation carried a condition was rebuilt when
            // the condition was resolved, so the pattern written here is not
            // the one that has a type. There is nothing to display for it that
            // the rebuilt one does not already have.
            final Type deducedType = typeMap.getTypeOpt(pat);
            if (deducedType != null && !realType.equals(deducedType)) {
              realTypes.put(pat, realType);
            }
          };
      for (Ast.ValBind valBind : ((Ast.ValDecl) decl).valBinds) {
        if (valBind.exp instanceof Ast.CheckExp) {
          // 'val x = e check m' gives x the type of e with the conditions
          // added. That type is not written anywhere, and its base is not
          // known until now, so it is built here rather than by the key
          // builder. The expression and the pattern were deduced into the same
          // variable, so the pattern's type is the base.
          //
          // The base is the type displayed for the expression, not the type it
          // reduces to: 'm' adds a condition to whatever 'e' was shown to
          // satisfy, and does not take away what it already claimed.
          final Type.Key baseKey = typeMap.displayedKey(valBind.pat);
          if (baseKey != null) {
            realTypes.put(
                valBind.pat,
                Keys.alias(
                        "",
                        baseKey,
                        ImmutableList.of(),
                        ((Ast.CheckExp) valBind.exp).checks)
                    .toType(typeSystem));
          }
          continue;
        }
        if (valBind.exp instanceof Ast.Query) {
          // A scan over a checked or aliased type enumerates the values of
          // that type, so it is the type of the query's elements. The
          // annotation is written, not computed, and survives inference the
          // way one on a value binding does.
          final Type realType =
              queryRealType(
                  typeMap,
                  valBind.pat,
                  (Ast.Query) valBind.exp,
                  t -> requireNonNull(typeMap.displayedKey(t.exp)));
          if (realType != null) {
            realTypes.put(valBind.pat, realType);
            continue;
          }
        }
        deduceRealType(
            valBind.pat,
            null,
            valBind.exp,
            consumer,
            t -> requireNonNull(typeMap.displayedKey(t.exp)));
      }
    }
    return realTypes;
  }

  /**
   * Returns the type to display for a query whose scan names the type of what
   * it scans, or null if there is none to display.
   *
   * <p>Either half of the scan may name it: the pattern, as in {@code from n:
   * nat in [1, 2]}, or the source, as in {@code from n in ([1] : nat list)}.
   *
   * <p>The name is the elements' only while they are still the values the scan
   * produced. A step that computes new ones -- a {@code group}, an {@code
   * into}, a {@code yield} of anything but the scanned value itself -- gives
   * the query a different element type, and the name is not about it. {@code
   * from n: nat in [1, 2] yield n} is a {@code nat list}; {@code yield n + 0}
   * is an {@code int list}, because an operator drops a condition just as it
   * does in {@code fun decr (n: nat) = n - 1}.
   */
  private @Nullable Type queryRealType(
      TypeMap typeMap,
      Ast.Pat pat,
      Ast.Query query,
      Function<Ast.ExpressionType, Type.Key> expKeys) {
    if (query.steps.isEmpty() || !(query.steps.get(0) instanceof Ast.Scan)) {
      return null;
    }
    final Ast.Scan scan = (Ast.Scan) query.steps.get(0);
    final String name = scannedName(scan.pat);
    final Type writtenType = scanWrittenType(scan, expKeys);
    if (writtenType == null || !writtenType.containsAlias()) {
      return null;
    }
    for (Ast.FromStep step : skip(query.steps)) {
      if (!preservesElements(step, name)) {
        return null;
      }
    }
    final Type deduced = typeMap.getTypeOpt(pat);
    if (deduced == null || !deduced.isCollection()) {
      return null;
    }
    if (!deduced.elementType().equals(writtenType.unalias())) {
      return null;
    }
    return deduced instanceof ListType
        ? typeSystem.listType(writtenType)
        : typeSystem.bag(writtenType);
  }

  /**
   * Returns the name a scan pattern binds to the whole value it scans, or null
   * if it binds none.
   *
   * <p>A pattern that destructures binds parts, and it is the parts that have
   * types; no one name covers the whole value.
   */
  private static @Nullable String scannedName(Ast.Pat pat) {
    if (pat instanceof Ast.AnnotatedPat) {
      return scannedName(((Ast.AnnotatedPat) pat).pat);
    }
    return pat instanceof Ast.IdPat ? ((Ast.IdPat) pat).name : null;
  }

  /**
   * Returns the type written for the values a scan produces -- on the pattern,
   * or on the source -- or null if neither says.
   */
  private @Nullable Type scanWrittenType(
      Ast.Scan scan, Function<Ast.ExpressionType, Type.Key> expKeys) {
    if (scan.pat instanceof Ast.AnnotatedPat && scannedName(scan.pat) != null) {
      return toType(((Ast.AnnotatedPat) scan.pat).type, typeSystem, expKeys);
    }
    if (scan.exp instanceof Ast.AnnotatedExp) {
      final Type sourceType =
          toType(((Ast.AnnotatedExp) scan.exp).type, typeSystem, expKeys);
      return sourceType.isCollection() ? sourceType.elementType() : null;
    }
    return null;
  }

  /**
   * Returns whether a step leaves the query's elements the values the scan
   * produced, so that a name written on them is still theirs. {@code name} is
   * what the scan bound them to, or null if it bound no one name.
   */
  private static boolean preservesElements(
      Ast.FromStep step, @Nullable String name) {
    switch (step.op) {
      case WHERE:
      case REQUIRE:
      case ORDER:
      case SKIP:
      case TAKE:
      case DISTINCT:
      case UNORDER:
        return true;
      case YIELD:
        // Yielding the scanned value itself changes nothing.
        final Ast.Yield yield = (Ast.Yield) step;
        return yield.binder == null
            && yield.exp instanceof Ast.Id
            && ((Ast.Id) yield.exp).name.equals(name);
      default:
        return false;
    }
  }

  private @Nullable Type deduceRealType(
      Ast.Pat pat,
      @Nullable Type annotatedType,
      Ast.Exp exp,
      BiConsumer<Ast.Pat, Type> consumer,
      Function<Ast.ExpressionType, Type.Key> expKeys) {
    // An annotation that uses 'typeof' names the type its expression was shown
    // to have, so it is resolved here rather than skipped: 'val x: typeof n'
    // displays what 'val x: nat' displays.
    if (pat instanceof Ast.AnnotatedPat) {
      final Ast.AnnotatedPat annotatedPat = (Ast.AnnotatedPat) pat;
      final Type annotatedType2 =
          toType(annotatedPat.type, typeSystem, expKeys);
      final Type realType =
          deduceRealType(
              annotatedPat.pat, annotatedType2, exp, consumer, expKeys);
      if (realType != null) {
        consumer.accept(pat, realType);
        return realType;
      }
    }
    if (pat instanceof Ast.IdPat) {
      if (annotatedType != null) {
        consumer.accept(pat, annotatedType);
        return annotatedType;
      }
    }
    if (exp instanceof Ast.AnnotatedExp) {
      final Ast.AnnotatedExp annotatedExp = (Ast.AnnotatedExp) exp;
      final Type annotatedType2 =
          toType(annotatedExp.type, typeSystem, expKeys);
      final Type realType =
          deduceRealType(
              pat, annotatedType2, annotatedExp.exp, consumer, expKeys);
      if (realType != null) {
        consumer.accept(pat, realType);
        return realType;
      }
    }
    // A conversion displays the type it was asked for, as an annotation
    // does. Inference gives the meet, which for a checked type is the type
    // it abbreviates, so without this a conversion would display the base
    // type and lose the record of what it verified.
    if (exp instanceof Ast.Cast && pat instanceof Ast.IdPat) {
      final Type realType = castRealType((Ast.Cast) exp, expKeys);
      consumer.accept(pat, realType);
      return realType;
    }
    if (exp instanceof Ast.ListExp) {
      final Ast.ListExp listExp = (Ast.ListExp) exp;
      if (!listExp.args.isEmpty()) {
        final Type annotatedType2 =
            annotatedType instanceof ListType
                ? annotatedType.elementType()
                : null;
        final Type elementType =
            deduceRealType(annotatedType2, listExp.args.get(0), expKeys);
        if (elementType != null) {
          final Type realType = typeSystem.listType(elementType);
          consumer.accept(pat, realType);
          return realType;
        }
      }
    }
    return null;
  }

  /**
   * Returns the type a conversion displays: {@code e as t} has type {@code t},
   * and {@code e asOpt t} has type {@code t option}.
   */
  private Type castRealType(
      Ast.Cast cast, Function<Ast.ExpressionType, Type.Key> expKeys) {
    final Type castType = toType(cast.type, typeSystem, expKeys);
    return cast.op == Op.AS ? castType : typeSystem.option(castType);
  }

  private @Nullable Type deduceRealType(
      @Nullable Type annotatedType,
      Ast.Exp exp,
      Function<Ast.ExpressionType, Type.Key> expKeys) {
    if (exp instanceof Ast.AnnotatedExp) {
      final Ast.AnnotatedExp annotatedExp = (Ast.AnnotatedExp) exp;
      final Type annotatedType2 =
          toType(annotatedExp.type, typeSystem, expKeys);
      final Type realType =
          deduceRealType(annotatedType2, annotatedExp.exp, expKeys);
      if (realType != null) {
        return realType;
      }
    }
    if (exp instanceof Ast.Cast) {
      return castRealType((Ast.Cast) exp, expKeys);
    }
    if (exp instanceof Ast.ListExp) {
      final Ast.ListExp listExp = (Ast.ListExp) exp;
      if (!listExp.args.isEmpty()) {
        final Type annotatedType2 =
            annotatedType instanceof ListType
                ? annotatedType.elementType()
                : null;
        final Type elementType =
            deduceRealType(annotatedType2, listExp.args.get(0), expKeys);
        if (elementType != null) {
          return typeSystem.listType(elementType);
        }
      }
    }
    return annotatedType;
  }

  /** Registers that an AST node maps to a type term. */
  private <E extends AstNode> E reg(E node, Term term) {
    requireNonNull(node);
    requireNonNull(term);
    map.put(node, term);
    return node;
  }

  /**
   * Registers that an AST node maps to a type term and is equivalent to a
   * variable.
   */
  private <E extends AstNode> E reg(E node, Variable variable, Term term) {
    requireNonNull(node);
    requireNonNull(variable);
    requireNonNull(term);
    equiv(variable, term);
    map.put(node, term);
    return node;
  }

  /**
   * Registers that a type variable is equivalent to at least one of a list of
   * terms.
   */
  private void constrain(
      Variable arg, Variable result, PairList<Term, Term> argResults) {
    constrain(null, arg, result, argResults);
  }

  /**
   * As {@link #constrain(Variable, Variable, PairList)}, but records the name
   * of the overloaded function. If the constraint cannot be resolved (its
   * argument type never becomes concrete), the name is used to form a predicate
   * of a qualified type, and in error messages.
   */
  private void constrain(
      @Nullable String name,
      Variable arg,
      Variable result,
      PairList<Term, Term> argResults) {
    constraints.add(unifier.constraint(name, arg, result, argResults));
  }

  /**
   * Returns the name of a user-declared overload ({@code over}/{@code inst}),
   * or null if {@code fn} is not an identifier or names a built-in overload.
   * Only user overloads can generalize to a qualified type.
   */
  private static @Nullable String overloadName(TypeEnv e, Ast.Exp fn) {
    if (fn instanceof Ast.Id && e.hasOverloaded(((Ast.Id) fn).name)) {
      return ((Ast.Id) fn).name;
    }
    return null;
  }

  /**
   * Adds a constraint that {@code c} is a collection of {@code v}. The
   * orderedness is left to be determined; if nothing else constrains it, the
   * collection defaults to a bag when the type is read back.
   */
  private void isCollectionOf(Variable c, Variable v) {
    equiv(c, collectionTerm(v, unifier.variable()));
  }

  /**
   * Adds a constraint that {@code c1} and {@code c2} are collections (of {@code
   * v1} and {@code v2}) with the same orderedness. With the unified
   * representation the element/orderedness relationship is intrinsic to the
   * collection term, so this is plain unification on a shared orderedness
   * variable rather than a deferred list/bag disjunction.
   */
  private void sameOrderedness(
      Variable c1, Variable v1, Variable c2, Variable v2) {
    final Variable o = unifier.variable();
    equiv(c1, collectionTerm(v1, o));
    equiv(c2, collectionTerm(v2, o));
  }

  /**
   * How the input collection of an aggregate function links to that function's
   * parameter.
   */
  private enum AggKind {
    /**
     * A user-defined named function whose type is not yet available; use {@link
     * #isCollectionOf} so the function's own type can determine the kind
     * without conflicting with the input ordering.
     */
    USER_UNKNOWN,
    /**
     * Overloaded, polymorphic, or otherwise unknown; use {@link
     * #sameOrderedness} to link to the input's ordering.
     */
    POLYMORPHIC,
    /** The function's parameter type is a bag. */
    BAG,
    /**
     * The function's parameter type is a collection, so it works on a list and
     * on a bag alike; leave the orderedness free, as {@link #USER_UNKNOWN}
     * does, and let the input or the function's own type decide it.
     */
    COLLECTION,
    /** The function's parameter type is a list. */
    LIST
  }

  /**
   * Returns how the input collection of an aggregate function {@code fn} links
   * to that function's parameter.
   *
   * <p>Uses {@code getTypeOpt}, not {@code getType}, to avoid re-registering
   * the function expression with its raw type (which would overwrite the
   * instantiated type registered by {@code deduceApplyFnType}).
   */
  private AggKind aggKind(TypeEnv e, Ast.Exp fn) {
    if (fn instanceof Ast.Id) {
      final Ast.Id id = (Ast.Id) fn;
      if (e.hasOverloaded(id.name)) {
        return AggKind.POLYMORPHIC;
      }
      Type type = e.getTypeOpt(id.name);
      if (type == null) {
        // Type not available (user-defined function in current compilation
        // unit).
        return AggKind.USER_UNKNOWN;
      }
      return aggKindOfType(type);
    }
    // For qualified names (e.g., Relational.nonEmpty, Fn.id), try to
    // extract the type from the record structure.
    if (fn instanceof Ast.Apply) {
      final Ast.Apply apply = (Ast.Apply) fn;
      if (apply.fn.op == Op.RECORD_SELECTOR && apply.arg instanceof Ast.Id) {
        Type argType = e.getTypeOpt(((Ast.Id) apply.arg).name);
        if (argType instanceof RecordType) {
          String fieldName = ((Ast.RecordSelector) apply.fn).name;
          Type fieldType = ((RecordType) argType).argNameTypes.get(fieldName);
          if (fieldType != null) {
            return aggKindOfType(fieldType);
          }
        }
      }
    }
    // For anonymous functions and other non-Id expressions,
    // link to input ordering.
    return AggKind.POLYMORPHIC;
  }

  /**
   * Walks an AST type and checks that every type-constructor reference is bound
   * and has the right number of arguments. Used for type aliases, where {@link
   * TypeToTermConverter#typeTerm} is not invoked and therefore unification
   * would never see the error.
   *
   * <p>A {@code type} declaration is not recursive, and the bindings in a
   * {@code type ... and ...} group are simultaneous, so a name declared by the
   * declaration itself is not yet bound and is rejected here.
   */
  static void checkTypeConstructorArities(
      TypeSystem typeSystem, Ast.Type type) {
    checkTypeConstructorArities(typeSystem, type, ImmutableSet.of());
  }

  /**
   * As {@link #checkTypeConstructorArities(TypeSystem, Ast.Type)}, but treats
   * each name in {@code declaring} as bound. A {@code datatype} may be
   * recursive, and a group joined by {@code and} mutually so, so the names the
   * declaration itself is introducing are in scope in its constructors'
   * argument types although the type system does not hold them yet.
   */
  static void checkTypeConstructorArities(
      TypeSystem typeSystem, Ast.Type type, Set<String> declaring) {
    type.accept(
        new Visitor() {
          @Override
          protected void visit(Ast.NamedType namedType) {
            if (!declaring.contains(namedType.name)) {
              final Type resolved = typeSystem.lookupOpt(namedType.name);
              if (resolved == null) {
                throw new CompileException(
                    "unbound type constructor: " + namedType.name,
                    false,
                    namedType.pos());
              }
              checkTypeConstructorArity(namedType, resolved);
            }
            super.visit(namedType);
          }
        });
  }

  /**
   * Verifies that a type-constructor application has the right number of
   * arguments. {@code type} is the registered type for {@code namedType.name},
   * or null if the name is not yet bound (in which case the check is skipped
   * and unification will report the error later).
   */
  private static void checkTypeConstructorArity(
      Ast.NamedType namedType, @Nullable Type type) {
    final int expectedArity;
    if (type instanceof ForallType) {
      expectedArity = ((ForallType) type).parameterCount;
    } else if (type instanceof ParameterizedType) {
      expectedArity = ((ParameterizedType) type).parameterTypes.size();
    } else if (type == null) {
      return;
    } else {
      expectedArity = 0;
    }
    final int actualArity = namedType.types.size();
    if (actualArity != expectedArity) {
      throw new CompileException(
          format(
              "type constructor %s given %d argument%s, wants %d",
              namedType.name,
              actualArity,
              actualArity == 1 ? "" : "s",
              expectedArity),
          false,
          namedType.pos());
    }
  }

  /**
   * Verifies that a type constructor is bound. {@code type} is the registered
   * type for {@code namedType.name}, or null if the name is not bound.
   *
   * <p>An unbound name reaches unification as a term that no type can be made
   * from, and unification finds a conflict for it only sometimes -- as it does
   * for the "true" in "val b: true = false" -- so it is checked here rather
   * than left to {@link TypeMap}.
   */
  private static void checkTypeConstructorBound(
      Ast.NamedType namedType, @Nullable Type type) {
    if (type == null) {
      throw new CompileException(
          "unbound type constructor: " + namedType.name,
          false,
          namedType.pos());
    }
  }

  /** Returns the aggregate kind for a function type. */
  private static AggKind aggKindOfType(Type type) {
    if (type instanceof MultiType) {
      return AggKind.POLYMORPHIC;
    }
    if (type instanceof ForallType) {
      type = ((ForallType) type).type;
    }
    if (type instanceof FnType) {
      final Type paramType = ((FnType) type).paramType;
      if (paramType instanceof ListType) {
        return AggKind.LIST;
      }
      if (paramType instanceof DataType) {
        final String name = ((DataType) paramType).name;
        if (name.equals(BAG_TY_CON)) {
          return AggKind.BAG;
        }
        if (name.equals(COLLECTION_TY_CON)) {
          return AggKind.COLLECTION;
        }
      }
    }
    return AggKind.POLYMORPHIC;
  }

  /**
   * Adds a constraint that {@code c} (of {@code v}) is the meet of collections
   * {@code c0} (of {@code v0}) and {@code c1} (of {@code v1}): a list if both
   * inputs are lists, otherwise a bag.
   */
  private void meetCollections(
      Term c0, Variable v0, Term c1, Variable v1, Variable c, Variable v) {
    // Each of c0, c1, c is a collection; the result orderedness is the meet of
    // the two input orderednesses (a list only if both inputs are lists,
    // otherwise a bag).
    final Variable o0 = unifier.variable();
    final Variable o1 = unifier.variable();
    final Variable o = unifier.variable();
    equiv(toVariable(c0), collectionTerm(v0, o0));
    equiv(toVariable(c1), collectionTerm(v1, o1));
    equiv(c, collectionTerm(v, o));
    meetOrderedness(o, o0, o1);
  }

  /**
   * Adds a constraint that orderedness {@code o} is the meet of {@code o0} and
   * {@code o1}: ordered if both are ordered, otherwise unordered.
   */
  private void meetOrderedness(Variable o, Variable o0, Variable o1) {
    final Term ordered = unifier.atom(ORDERED);
    final Term unordered = unifier.atom(UNORDERED);
    final Constraint.Action orderedAction = Constraint.equiv(o, ordered);
    final Constraint.Action unorderedAction = Constraint.equiv(o, unordered);
    final PairList<Term, Constraint.Action> termActions = PairList.of();
    termActions.add(argTerm(ordered, ordered), orderedAction);
    termActions.add(argTerm(ordered, unordered), unorderedAction);
    termActions.add(argTerm(unordered, ordered), unorderedAction);
    termActions.add(argTerm(unordered, unordered), unorderedAction);
    constraints.add(
        unifier.constraint(toVariable(argTerm(o0, o1)), termActions));
  }

  /**
   * Adds a constraint that {@code c} (of {@code v}) is the meet of the
   * collections in {@code args}: a list if all inputs are lists, otherwise a
   * bag.
   */
  private void meetCollections(List<Term> args, Variable c, Variable v) {
    if (args.isEmpty()) {
      throw new IllegalArgumentException("no args");
    }
    Term arg0 = args.get(0);
    isCollectionOf(toVariable(arg0), v);
    isCollectionOf(c, v);
    for (Term arg : skip(args)) {
      isCollectionOf(toVariable(arg), v);
      meetCollections(arg0, v, arg, v, c, v);
    }
  }

  /**
   * Deduces a {@code yield} expression's type.
   *
   * <p>Singleton records are treated specially. The type of {@code yield {x =
   * y}} is not a record type but the type of {@code y}. The step has the same
   * effect as {@code yield y}, except that it introduces {@code x} into the
   * namespace.
   */
  private Ast.Exp deduceYieldType(TypeEnv e, Ast.Exp node, Variable v) {
    return deduceExpType(e, node, v);
  }

  /**
   * Checks that a character constant contains exactly one character, throwing a
   * {@link TypeException} if not. The parser stores the content of an invalid
   * constant (e.g. {@code #""} or {@code #"ab"}) as a {@link String} rather
   * than a {@link Character}. {@code node} is an {@link Ast.Literal} or {@link
   * Ast.LiteralPat}.
   */
  private static void checkCharLiteral(AstNode node) {
    final Comparable value =
        node instanceof Ast.Literal
            ? ((Ast.Literal) node).value
            : ((Ast.LiteralPat) node).value;
    if (!(value instanceof Character)) {
      throw new TypeException("character constant not length one", node.pos());
    }
  }

  /**
   * Checks that an {@code int} or {@code word} literal value fits its type,
   * throwing a {@link TypeException} if not. {@code int} is signed 32-bit;
   * {@code word} is unsigned 64-bit. {@code node} is an {@link Ast.Literal} or
   * {@link Ast.LiteralPat}.
   */
  private static void checkLiteralRange(AstNode node, PrimitiveType type) {
    final Comparable comparable =
        node instanceof Ast.Literal
            ? ((Ast.Literal) node).value
            : ((Ast.LiteralPat) node).value;
    final BigInteger i = ((BigDecimal) comparable).toBigInteger();
    switch (type) {
      case INT:
        // 'int' is signed 32-bit; negatives are allowed and bitLength excludes
        // the sign bit.
        validateLiteralRange(type, i, true, 31, "" + i, node.pos());
        return;
      case WORD:
        // 'word' is unsigned 64-bit; negatives are not allowed.
        validateLiteralRange(type, i, false, 64, "0w" + i, node.pos());
    }
  }

  private static void validateLiteralRange(
      PrimitiveType type,
      BigInteger i,
      boolean signed,
      int bits,
      String text,
      Pos pos) {
    if (i.bitLength() > bits || !signed && i.signum() < 0) {
      throw new TypeException(
          format(
              "literal '%s' is too large for type %s",
              first(pos.text(), text), type),
          pos);
    }
  }

  private Ast.Exp deduceExpType(TypeEnv e, Ast.Exp node, Variable v) {
    final List<Ast.Exp> args2;
    final Variable v2;
    final PairList<Ast.IdPat, Term> termMap;
    switch (node.op) {
      case ATTRIBUTED_EXP:
        return deduceExpType(e, ((Ast.AttributedExp) node).exp, v);
      case BOOL_LITERAL:
        return reg(node, v, toTerm(PrimitiveType.BOOL));
      case CHAR_LITERAL:
        checkCharLiteral(node);
        return reg(node, v, toTerm(PrimitiveType.CHAR));
      case INT_LITERAL:
        checkLiteralRange(node, PrimitiveType.INT);
        return reg(node, v, toTerm(PrimitiveType.INT));
      case INTERNAL_LITERAL:
        return reg(node, v, (Variable) ((Ast.Literal) node).value);
      case REAL_LITERAL:
        return reg(node, v, toTerm(PrimitiveType.REAL));
      case STRING_LITERAL:
        return reg(node, v, toTerm(PrimitiveType.STRING));
      case UNIT_LITERAL:
        return reg(node, v, toTerm(PrimitiveType.UNIT));
      case WORD_LITERAL:
        checkLiteralRange(node, PrimitiveType.WORD);
        return reg(node, v, toTerm(PrimitiveType.WORD));

      case AS:
      case AS_OPT:
        return deduceCastType(e, (Ast.Cast) node, v);

      case CHECK_EXP:
        return deduceCheckExpType(e, (Ast.CheckExp) node, v);

      case ANNOTATED_EXP:
        return deduceAnnotatedExpType(e, (Ast.AnnotatedExp) node, v);

      case ANDALSO:
      case ORELSE:
      case IMPLIES:
        return infix(e, (Ast.InfixCall) node, v, PrimitiveType.BOOL);

      case TUPLE:
        final Ast.Tuple tuple = (Ast.Tuple) node;
        final List<Term> types = new ArrayList<>();
        args2 = new ArrayList<>();
        for (Ast.Exp arg : tuple.args) {
          final Variable vArg = unifier.variable();
          args2.add(deduceExpType(e, arg, vArg));
          types.add(vArg);
        }
        return reg(tuple.copy(args2), v, tupleTerm(types));

      case LIST:
        final Ast.ListExp list = (Ast.ListExp) node;
        final Variable vArg2 = unifier.variable();
        args2 = new ArrayList<>();
        for (Ast.Exp arg : list.args) {
          args2.add(deduceExpType(e, arg, vArg2));
        }
        return reg(list.copy(args2), v, listTerm(vArg2));
      case RANGE_LIST:
        return deduceRangeListType(e, (Ast.RangeList) node, v);
      case RECORD:
        return deduceRecordType(e, (Ast.Record) node, v);

      case LET:
        final Ast.Let let = (Ast.Let) node;
        termMap = PairList.of();
        TypeEnv e2 = e;
        final List<Ast.Decl> decls = new ArrayList<>();
        for (Ast.Decl decl : let.decls) {
          // Snapshot the variables that exist before this declaration; any
          // variable the declaration introduces that is not reachable from one
          // of these is local, and can be generalized (let-polymorphism).
          final List<Variable> priorVars = unifier.variables();
          final Ast.Decl decl2 = deduceDeclType(e2, decl, termMap);
          decls.add(decl2);
          final TypeEnv e3 = bindDeclGeneralized(e2, termMap, priorVars, decl2);
          recordLocalExps(e3, e2, decl2);
          e2 = e3;
          termMap.clear();
        }
        final Ast.Exp exp2 = deduceExpType(e2, let.exp, v);
        final Ast.Let let2 = let.copy(decls, exp2);
        return reg(let2, v);

      case RECORD_SELECTOR:
        final Ast.RecordSelector recordSelector = (Ast.RecordSelector) node;
        throw new TypeException(
            format(
                "unresolved flex record (can't tell what fields there are "
                    + "besides #%s)",
                recordSelector.name),
            recordSelector.pos());

      case IF:
        return deduceIfType(e, (Ast.If) node, v);

      case RAISE:
        return deduceRaiseType(e, (Ast.Raise) node, v);

      case CASE:
        return deduceCaseType(e, (Ast.Case) node, v);

      case FROM:
      case EXISTS:
      case FORALL:
        // "(from exp: v50 as id: v60 [, exp: v51 as id: v61]...
        //  [where filterExp: v5] [yield yieldExp: v4]): v"
        // "(exists exp: v50 as id: v60 [, exp: v51 as id: v61]...
        //  [where filterExp: v5] [yield yieldExp: v4]): v" (v boolean)
        // "(forall exp: v50 as id: v60 [, exp: v51 as id: v61]...
        //   require requireExp: v21): v" (v boolean)
        return deduceQueryType(e, (Ast.Query) node, v);

      case ID:
        return deduceIdType(e, (Ast.Id) node, v);

      case OP_SECTION:
        final Ast.OpSection opSection = (Ast.OpSection) node;
        final String opName = "op " + opSection.name;
        final Term opTerm =
            e.get(typeSystem, opName, TypeEnv.unbound(opSection));
        preferredOverload(BuiltIn.BY_ML_NAME.get(opName), v);
        return reg(opSection, v, opTerm);

      case ORDINAL:
        return deduceOrdinalType(e, (Ast.Ordinal) node, v);

      case CURRENT:
        final Ast.Current current = (Ast.Current) node;
        final Term term2 = checkInQuery(e, current);
        return reg(current, v, term2);

      case TYPE_STRING:
        return deduceTypeStringType(e, (Ast.TypeString) node, v);

      case ELEMENTS:
        final Ast.Elements elements = (Ast.Elements) node;
        checkInCompute(e, elements);
        final Triple step4 = last(computeStack.rightList());
        return reg(elements, v, requireNonNull(step4.c));

      case FN:
        final Ast.Fn fn = (Ast.Fn) node;
        final Variable resultVariable = unifier.variable();
        final List<Ast.Match> matchList = new ArrayList<>();
        for (Ast.Match match : fn.matchList) {
          matchList.add(deduceMatchType(e, match, v, resultVariable));
        }
        final Ast.Fn fn2b = fn.copy(matchList);
        return reg(fn2b, v);

      case APPLY:
        return deduceApplyOrPostfixType(e, (Ast.Apply) node, v);
      case POSTFIX_APP:
        return deducePostfixAppType(e, (Ast.PostfixApp) node, v);

      case AGGREGATE:
        final AggFrame aggFrame = aggregateTripleStack.peek();
        if (aggFrame == null) {
          throw new CompileException(
              "'over' is only valid in 'compute'", false, node.pos());
        }
        if (aggFrame.activeCount > 0) {
          throw new CompileException(
              "'over' is not valid in 'over'", false, node.pos());
        }
        return deduceAggregateType(aggFrame, (Ast.Aggregate) node, v);

      case AT:
      case CARET:
      case COMPOSE:
      case PLUS:
      case MINUS:
      case TIMES:
      case DIVIDE:
      case DIV:
      case MOD:
      case EQ:
      case NE:
      case GE:
      case GT:
      case LE:
      case LT:
      case ELEM:
      case NOT_ELEM:
      case CONS:
        return infix(e, (Ast.InfixCall) node, v);

      case NEGATE:
        return prefix(e, (Ast.PrefixCall) node, v);

      default:
        throw new AssertionError("cannot deduce type for " + node.op);
    }
  }

  /**
   * Registers the preferred overload of a built-in operator such as "op +" or
   * "op ~", or a built-in function such as "abs".
   */
  private void preferredOverload(@Nullable BuiltIn builtIn, Variable v) {
    if (builtIn == null) {
      return;
    }
    builtIn.prefer(
        preferredType -> {
          final Constraint.Action noAction = (actualArg, term1, consumer) -> {};
          final Function<Term, Term> fnType =
              arg ->
                  fnTerm(
                      builtIn == BuiltIn.OP_NEGATE || builtIn == BuiltIn.ABS
                          ? arg
                          : tupleTerm(ImmutableList.of(arg, arg)),
                      arg);
          Variable v3 = unifier.variable();
          equiv(v, fnType.apply(v3));
          preferredTypes.add(v3, preferredType);

          // One candidate for each type the operator is defined for, such
          // as int, real, word and decimal for "op +".
          final PairList<Term, Constraint.Action> termActions = PairList.of();
          for (PrimitiveType t : overloadDomain(builtIn)) {
            termActions.add(fnType.apply(toTerm(t)), noAction);
          }
          if (isDefinedForDecimal(builtIn)) {
            final Type decimal = typeSystem.lookup(BuiltIn.Eqtype.DECIMAL);
            termActions.add(
                fnType.apply(toTerm(decimal, Subst.EMPTY)), noAction);
          }
          constraints.add(unifier.constraint(v, termActions));
        });
  }

  /** Throws if the current expression is not within a query. */
  @CanIgnoreReturnValue
  private Term checkInQuery(TypeEnv e, Ast.Exp node) {
    return e.get(
        typeSystem, BuiltIn.Z_CURRENT.mlName, TypeEnv.onlyValidInQuery(node));
  }

  /**
   * Deduces the type of a conversion, {@code e as t} or {@code e asOpt t}.
   *
   * <p>{@code as} has the type it converts to, and constrains {@code e} to the
   * same type; {@code asOpt} has that type wrapped in {@code option}. The check
   * itself is inserted by {@link Resolver}, which has the value to check.
   */
  private Ast.Exp deduceCastType(TypeEnv e, Ast.Cast cast, Variable v) {
    final Variable vExp = cast.op == Op.AS ? v : unifier.variable();
    final Ast.Type type = deduceTypeType(e, cast.type, vExp);
    final Ast.Exp exp = deduceExpType(e, cast.exp, vExp);
    final Ast.Cast cast2 = cast.copy(exp, type);
    return cast.op == Op.AS
        ? reg(cast2, v)
        : reg(cast2, v, unifier.apply(OPTION_TY_CON, vExp));
  }

  /**
   * Deduces the type of an expression with a condition, {@code e check m}.
   *
   * <p>The condition is typed against the type the expression's own conditions
   * are written against -- the type its aliases abbreviate -- so the base type
   * need never be materialized.
   *
   * <p>Typing it against the expression's own type would weaken that type. A
   * condition compares the value with something, {@code i < 100} with an {@code
   * int}, and where an alias meets a different type the meet takes the weaker
   * of the two; so writing a condition on a {@code nat} would take away the
   * condition that made it one. A condition is added to what the expression
   * already claims, never in place of it.
   */
  private Ast.Exp deduceCheckExpType(
      TypeEnv e, Ast.CheckExp checkExp, Variable v) {
    final Ast.Exp exp = deduceExpType(e, checkExp.exp, v);
    final Term term = requireNonNull(map.get(exp));
    final List<Ast.Fn> checks =
        deduceChecks(e, unaliasTerm(term), checkExp.checks);
    return reg(ast.checkExp(checkExp.pos(), exp, checks), v);
  }

  private Ast.Exp deduceAnnotatedExpType(
      TypeEnv e, Ast.AnnotatedExp annotatedExp, Variable v) {
    final Ast.Type type = deduceTypeType(e, annotatedExp.type, v);
    final Ast.Exp exp = deduceExpType(e, annotatedExp.exp, v);
    return reg(annotatedExp.copy(exp, type), v);
  }

  /**
   * Deduces the type of an {@code ordinal} keyword: {@code int}.
   *
   * <p>What the environment binds is not that type but the collection whose
   * rows the occurrence counts, put there by the step that produced it (see
   * {@link Triple#of}). Reading it here is what decides which step an {@code
   * ordinal} belongs to, and the collection must be ordered for it to mean
   * anything &mdash; which is not known until the types are resolved.
   */
  private Ast.Exp deduceOrdinalType(
      TypeEnv e, Ast.Ordinal ordinal, Variable v) {
    final Term c =
        e.get(
            typeSystem,
            BuiltIn.Z_ORDINAL.mlName,
            TypeEnv.onlyValidInQuery(ordinal));
    validations.add(
        resolved -> {
          if (resolved.typeMap.termToType(c).op() != Op.LIST) {
            throw new TypeException(
                "cannot use 'ordinal' in unordered query", ordinal.pos());
          }
        });
    return reg(ordinal, v, toTerm(PrimitiveType.INT));
  }

  /**
   * Deduces the type of a {@code type_string} expression: {@code string}. The
   * operand is type-checked (so its type appears in the type map for the
   * resolver to render) but never evaluated.
   */
  private Ast.Exp deduceTypeStringType(
      TypeEnv e, Ast.TypeString typeString, Variable v) {
    final Variable vOperand = unifier.variable();
    final Ast.Exp operand = deduceExpType(e, typeString.exp, vOperand);
    return reg(typeString.copy(operand), v, toTerm(PrimitiveType.STRING));
  }

  /**
   * Throws if the current expression is not within a {@code compute} clause.
   */
  @CanIgnoreReturnValue
  private Term checkInCompute(TypeEnv e, Ast.Exp node) {
    return e.get(
        typeSystem,
        BuiltIn.Z_ELEMENTS.mlName,
        TypeEnv.onlyValidInCompute(node));
  }

  private Ast.Type deduceTypeType(TypeEnv e, Ast.Type type, Variable v) {
    final Map<String, Variable> scope =
        tyVarScopes.isEmpty() ? ImmutableMap.of() : tyVarScopes.peek();
    // A type written here may carry a condition, and the condition has to be
    // resolved for Resolver to compile it, exactly as in a declaration.
    final Ast.Type type2 = checkTypes(e, type);
    return new TypeToTermConverter(e, scope).typeTerm(type2, v);
  }

  private Ast.Query deduceQueryType(TypeEnv e, Ast.Query query, Variable v) {
    final PairList<Ast.Id, Variable> fieldVars = PairList.of();
    final List<Ast.FromStep> steps2 = new ArrayList<>();

    // An empty "from" is "unit list". Ordered.
    final Variable v11 = toVariable(recordTerm(ImmutableSortedMap.of()));
    final Sequence c11 = listTerm(v11);
    Triple p = new Triple(e, e, v11, toVariable(c11));
    for (Ord<Ast.FromStep> step : Ord.zip(query.steps)) {
      // Whether this is the last step. (The synthetic "yield" counts as a last
      // step.)
      final boolean lastStep = step.i == query.steps.size() - 1;
      p = deduceStepType(step.e, p, fieldVars, steps2);
      switch (step.e.op) {
        case COMPUTE:
        case INTO:
        case REQUIRE:
          if (step.e.op == Op.REQUIRE && query.op != Op.FORALL
              || step.e.op == Op.COMPUTE && query.op != Op.FROM
              || step.e.op == Op.INTO && query.op != Op.FROM) {
            String message =
                format(
                    "'%s' step must not occur in '%s'",
                    step.e.op.lowerName, query.op.lowerName);
            throw new CompileException(message, false, step.e.pos());
          }
          if (!lastStep) {
            String message =
                format(
                    "'%s' step must be last in '%s'",
                    step.e.op.lowerName, query.op.lowerName);
            throw new CompileException(
                message, false, query.steps.get(step.i + 1).pos());
          }
          break;
      }
    }
    if (query.op == Op.FORALL) {
      AstNode step = query.steps.isEmpty() ? query : last(query.steps);
      if (step.op != Op.REQUIRE) {
        throw new CompileException(
            "last step of 'forall' must be 'require'", false, step.pos());
      }
    }

    Term term =
        query.op == Op.EXISTS || query.op == Op.FORALL
            ? toTerm(PrimitiveType.BOOL)
            : query.isCompute() || query.isInto() ? p.v : requireNonNull(p.c);
    return reg(query.copy(steps2), v, term);
  }

  private Triple deduceStepType(
      Ast.FromStep step,
      Triple p,
      PairList<Ast.Id, Variable> fieldVars,
      List<Ast.FromStep> steps) {
    final Ast.Pat pat;
    switch (step.op) {
      case SCAN:
      case LEFT_JOIN:
      case RIGHT_JOIN:
      case FULL_JOIN:
        return deduceScanStepType((Ast.Scan) step, p, fieldVars, steps);

      case WHERE:
        final Ast.Where where = (Ast.Where) step;
        final Variable v5 = unifier.variable();
        final Ast.Exp filter2 = deduceExpType(p.e, where.exp, v5);
        equiv(v5, toTerm(PrimitiveType.BOOL));
        steps.add(where.copy(filter2));
        return p;

      case REQUIRE:
        final Ast.Require require = (Ast.Require) step;
        final Variable v21 = unifier.variable();
        final Ast.Exp filter3 = deduceExpType(p.e, require.exp, v21);
        equiv(v21, toTerm(PrimitiveType.BOOL));
        steps.add(require.copy(filter3));
        return p;

      case DISTINCT:
        // Output of "distinct" has same ordering and element type as input.
        final Ast.Distinct distinct = (Ast.Distinct) step;
        steps.add(distinct);
        return p;

      case SKIP:
        // "skip" is allowed for ordered and unordered collections (though it
        // makes less sense if the collection is unordered). The output has the
        // same type as the input. The skip expression must be an int.
        final Ast.Skip skip = (Ast.Skip) step;
        final Variable v11 = unifier.variable();
        final Ast.Exp skipCount = deduceExpType(p.root, skip.exp, v11);
        equiv(v11, toTerm(PrimitiveType.INT));
        steps.add(skip.copy(skipCount));
        return p;

      case TAKE:
        // "take" is allowed for ordered and unordered collections (though it
        // makes less sense if the collection is unordered). The output has the
        // same type as the input. The take expression must be an int.
        final Ast.Take take = (Ast.Take) step;
        final Variable v12 = unifier.variable();
        final Ast.Exp takeCount = deduceExpType(p.root, take.exp, v12);
        equiv(v12, toTerm(PrimitiveType.INT));
        steps.add(take.copy(takeCount));
        return p;

      case UNION:
      case EXCEPT:
      case INTERSECT:
        final Ast.SetStep setStep = (Ast.SetStep) step;
        final List<Ast.Exp> args2 = new ArrayList<>();
        final List<Term> terms = new ArrayList<>();
        terms.add(requireNonNull(p.c));
        for (Ast.Exp arg : setStep.args) {
          final Variable v15 = unifier.variable();
          terms.add(v15);
          args2.add(deduceExpType(p.root, arg, v15));
        }
        final Variable c4 = unifier.variable();
        meetCollections(terms, c4, p.v);
        steps.add(setStep.copy(setStep.distinct, args2));
        return Triple.of(p.root, p.e, p.v, c4);

      case YIELD:
        return deduceYieldStepType((Ast.Yield) step, p, fieldVars, steps);

      case YIELD_ALL:
        return deduceYieldAllStepType((Ast.YieldAll) step, p, fieldVars, steps);

      case ORDER:
        final Ast.Order order = (Ast.Order) step;
        final Ast.Order order2 = validateOrder(order);
        final Ast.Exp exp = deduceExpType(p.e, order2.exp, unifier.variable());
        steps.add(order2.copy(exp));
        return Triple.of(p.root, p.e, p.v, toVariable(listTerm(p.v)));

      case UNORDER:
        final Ast.Unorder unorder = (Ast.Unorder) step;
        steps.add(unorder);
        return Triple.of(p.root, p.e, p.v, toVariable(bagTerm(p.v)));

      case GROUP:
      case COMPUTE:
        return deduceGroupStepType((Ast.Group) step, p, fieldVars, steps);

      case INTO:
        return deduceIntoStepType((Ast.Into) step, p, steps);

      case THROUGH:
        // from i in [1,2,3] through p in f
        //   f: int list -> string list
        //   expression: string list
        // p.v: int (i)
        // p.c: int list
        // v17: int list -> string list (f)
        // v18: string (p)
        // c18: string list (from i in [1,2,3] through p in f)
        final Ast.Through through = (Ast.Through) step;
        final Variable v18 = unifier.variable();
        final Variable c18 = unifier.variable();

        // Input collection (p.c) is either a bag of p.v or a list of p.v.
        isCollectionOf(requireNonNull(p.c), p.v);

        final List<PatTerm> termMap = new ArrayList<>();
        pat =
            deducePatType(p.root, through.pat, termMap::add, null, v18, t -> t);
        final Variable v17 = toVariable(fnTerm(p.c, c18));
        // "f" is applied to the whole collection - 'through p in f' is
        // 'from p in f (from ...)' - so it is evaluated before the query's
        // first row, and cannot see the query's own rows.
        final Ast.Exp throughExp = deduceExpType(p.root, through.exp, v17);
        isCollectionOf(c18, v18);
        // Register the rewritten node (the one added to 'steps', which the
        // resolver later looks up), not only the original: type resolution may
        // have rewritten the expression (e.g. 'List.map ...'), giving a new
        // node that would otherwise have no registered type.
        final Ast.Through through2 = through.copy(pat, throughExp);
        reg(through2, c18);
        steps.add(through2);
        TypeEnv e5 = p.root;
        fieldVars.clear();
        for (PatTerm e : termMap) {
          e5 = e5.bind(e.id.name, e.term);
          fieldVars.add(ast.id(Pos.ZERO, e.id.name), (Variable) e.term);
        }
        return Triple.of(p.root, e5, v18, c18);

      default:
        throw new AssertionError("unknown step type " + step.op);
    }
  }

  /**
   * Deduces the type of an {@code into} step. "into f" applies {@code f} to the
   * entire input collection; {@link #aggKind} decides how the function's
   * parameter links to the input, and {@link #deduceApplyFnType} handles
   * overloaded dispatch.
   */
  private Triple deduceIntoStepType(
      Ast.Into into, Triple p, List<Ast.FromStep> steps) {
    requireNonNull(p.c);
    final Variable rv = unifier.variable();
    final Ast.Exp intoExp;
    switch (aggKind(p.root, into.exp)) {
      case COLLECTION:
      case USER_UNKNOWN:
        // A collection parameter, or a user-defined function whose type is not
        // yet available. Link directly to p.c to preserve record type
        // propagation.
        intoExp = deduceExpType(p.root, into.exp, toVariable(fnTerm(p.c, rv)));
        break;
      case BAG:
        {
          // Bag-only function: decouple from input ordering so that
          // a bag function works with list input.
          final Variable intoCArg0 = unifier.variable();
          equiv(intoCArg0, bagTerm(p.v));
          intoExp =
              deduceExpType(
                  p.root, into.exp, toVariable(fnTerm(intoCArg0, rv)));
          break;
        }
      case LIST:
        {
          // List-only function: decouple from input ordering.
          final Variable intoCArg1 = unifier.variable();
          equiv(intoCArg1, listTerm(p.v));
          intoExp =
              deduceExpType(
                  p.root, into.exp, toVariable(fnTerm(intoCArg1, rv)));
          break;
        }
      default:
        {
          // Overloaded or polymorphic: use deduceApplyFnType for
          // dispatch, linked to input ordering.
          final Variable intoCArg = unifier.variable();
          sameOrderedness(intoCArg, p.v, p.c, p.v);
          final Variable intoVFn = unifier.variable();
          intoExp = deduceApplyFnType(p.root, into.exp, intoVFn, intoCArg, rv);
          reg(into.exp, intoVFn);
          equiv(intoVFn, fnTerm(intoCArg, rv));
          break;
        }
    }
    steps.add(into.copy(intoExp));
    return Triple.singleton(p.root, p.e, rv);
  }

  private Triple deduceScanStepType(
      Ast.Scan scan,
      Triple p,
      PairList<Ast.Id, Variable> fieldVars,
      List<Ast.FromStep> steps) {
    final Ast.Exp scanExp3;
    final Ast.Pat pat;
    final Variable v0 = unifier.variable();
    final Variable c0;
    final List<PatTerm> termMap = new ArrayList<>();
    final SourceKind sourceKind;
    requireNonNull(p.c);
    // The source of a 'right join' or 'full join' may have rows that match no
    // input row, so it must not depend on the query's input. We resolve it in
    // the outer environment ('root'), so that a reference to an input
    // variable fails to resolve, and we check explicitly for 'current' and
    // 'ordinal' (which resolve via the step stack, not the environment).
    final TypeEnv scanEnv;
    if (scan.op.optionalizesLeft() && scan.exp != null) {
      checkJoinSourceIndependent(scan.exp, fieldVars);
      scanEnv = p.root;
    } else {
      scanEnv = p.e;
    }
    if (scan.exp == null) {
      scanExp3 = null;
      // An unbounded scan yields its values in the natural order of the
      // variables that its pattern binds, so it is ordered, and leaves the
      // query as ordered as it found it.
      sourceKind = SourceKind.NONE;
      c0 = null;
    } else if (scan.exp.op == Op.FROM_EQ) {
      final Ast.Exp scanExp = ((Ast.PrefixCall) scan.exp).a;
      final Ast.Exp scanExp2 = deduceExpType(scanEnv, scanExp, v0);
      scanExp3 = ast.fromEq(scanExp2);
      sourceKind = SourceKind.SCALAR;
      c0 = null;
      reg(scanExp, v0);
    } else {
      c0 = unifier.variable();
      scanExp3 = deduceExpType(scanEnv, scan.exp, c0);
      reg(scan.exp, c0);
      sourceKind = SourceKind.COLLECTION;
    }
    // Fields bound by earlier steps; if this is a 'right join' or 'full join'
    // they become optional downstream.
    final int priorCount = fieldVars.size();
    pat = deducePatType(p.e, scan.pat, termMap::add, null, v0, t -> t);
    final TypeEnvHolder typeEnvs = new TypeEnvHolder(p.e);
    for (PatTerm patTerm : termMap) {
      typeEnvs.bind(patTerm.id.name, patTerm.term);
      Ast.Id id1 = ast.id(Pos.ZERO, patTerm.id.name);
      fieldVars.add(id1, (Variable) patTerm.term);
      reg(id1, patTerm.term);
    }
    // The 'on' clause sees the non-optional ('unwrapped') types, so resolve it
    // before wrapping any fields in 'option' below.
    final TypeEnv e4 = typeEnvs.typeEnv;
    // The collection of candidate pairs. It is created here, before the
    // constraints that give it a type, because the 'on' condition is evaluated
    // once per candidate pair: an 'ordinal' in it counts pairs, so this is the
    // collection whose orderedness decides whether it means anything. (Both
    // inputs must be ordered for the pairs to be.) An 'ordinal' in the extent
    // still counts input rows, reading the binding the previous step left; no
    // pair exists when the extent is evaluated.
    final Variable c = unifier.variable();
    final Ast.Exp scanCondition2;
    if (scan.condition != null) {
      final Variable v5 = unifier.variable();
      scanCondition2 =
          deduceExpType(
              e4.bind(BuiltIn.Z_ORDINAL.mlName, c), scan.condition, v5);
      equiv(v5, toTerm(PrimitiveType.BOOL));
    } else {
      scanCondition2 = null;
    }

    // An outer join makes the fields on one or both sides optional, so that an
    // absent row can be represented as 'NONE'. A 'left'/'full' join wraps the
    // newly scanned fields; a 'right'/'full' join wraps the fields of earlier
    // steps. Wrapping is additive, so nested outer joins stack 'option' layers
    // (e.g. 'option option'). Only the downstream environment ('outEnv') and
    // element type ('v') are affected, not the 'on' clause resolved above.
    TypeEnv outEnv = e4;
    if (scan.op.optionalizesLeft() || scan.op.optionalizesRight()) {
      for (int i = 0; i < fieldVars.size(); i++) {
        final boolean wrap =
            i < priorCount
                ? scan.op.optionalizesLeft()
                : scan.op.optionalizesRight();
        if (wrap) {
          final Ast.Id id = fieldVars.left(i);
          final Variable wrapped =
              equiv(unifier.variable(), optionTerm(fieldVars.right(i)));
          fieldVars.set(i, id, wrapped);
          outEnv = outEnv.bind(id.name, wrapped);
        }
      }
    }

    final Variable v = fieldVar(fieldVars, true);
    switch (sourceKind) {
      case NONE:
      case SCALAR:
        // Consider "from ... yield {i=1} join b = false".
        // p.c is "int list" or "int bag" - collection type from previous step
        // p.v is "int" - the element type of the input
        // c0 is null - the input is a list, but we don't care
        // v0 is "bool" - the element type of the input
        // c is "{i:int, b:bool} list" or "bag" - collection type of the query
        // v is "{i:int, b:bool}" - the element type of the query
        sameOrderedness(p.c, p.v, c, v);
        break;
      default:
        if (steps.isEmpty()) {
          // Consider "from (i, j) in [(1, true), (2, false)]".
          // c0 is "(int * bool) list" - the collection type of the input
          // v0 is "int * bool" - the element type of the input
          // c is "{i:int, j:bool} list" - the collection type of the query
          // v is "{i:int, j:bool}" - the element type of the query
          //
          // Constraints:
          //   * c is a collection of v, c0 is a collection of v0, and the two
          //     share the same orderedness,
          //   * c0 matches the type deduced for "[(1, true), (2, false)]"
          //   * v is a record type composed of the fields "{i, j}"
          sameOrderedness(requireNonNull(c0), v0, c, v);
        } else {
          // Consider processing the second step in
          //   "from i in [1, 2],
          //       b in [true, false]".
          // p.c is "int list" - the collection type of the input
          // p.v is "int" - the element type of the input
          // c0 is "bool list" - the collection type of the input
          // v0 is "bool" - the element type of the input
          // c is "{i:int, j:bool} list" - the collection type of the query
          // v is "{i:int, j:bool}" - the element type of the query
          //
          // Constraints:
          //   * c is a collection of v, and is the meet of p.c and c0 (a list
          //     only if p.c and c0 are both lists, otherwise a bag),
          //   * c0 matches the type deduced for "[true, false]"
          //   * v is a record type composed of the fields "{i, j}"
          meetCollections(
              p.c,
              unifier.variable(),
              requireNonNull(c0),
              unifier.variable(),
              c,
              v);
          isCollectionOf(requireNonNull(c0), v0);
        }
    }

    steps.add(scan.copy(pat, scanExp3, scanCondition2));
    return Triple.of(p.root, outEnv, v, c);
  }

  /**
   * Checks that the source expression of a 'right join' or 'full join' does not
   * depend on the query's input. Such a source may have rows that match no
   * input row, so it may not reference the variables of earlier steps, nor
   * 'current' or 'ordinal'.
   *
   * <p>This catches the obvious cases with a clear message; references to input
   * variables that are missed here (e.g. inside a nested query) still fail
   * because the source is type-resolved in the outer environment.
   */
  private void checkJoinSourceIndependent(
      Ast.Exp exp, PairList<Ast.Id, Variable> inputVars) {
    final Set<String> inputNames = new HashSet<>();
    inputVars.forEach((id, v) -> inputNames.add(id.name));
    exp.accept(
        new Visitor() {
          /** Names bound by an enclosing 'let', 'fn' or 'case'. */
          final Set<String> shadowed = new HashSet<>();

          /**
           * Nesting depth of enclosing queries; 'current' and 'ordinal' refer
           * to the input only at depth 0.
           */
          int queryDepth = 0;

          @Override
          protected void visit(Ast.Id id) {
            if (queryDepth == 0
                && inputNames.contains(id.name)
                && !shadowed.contains(id.name)) {
              throw referenceError(id.name, id.pos());
            }
          }

          @Override
          protected void visit(Ast.Current current) {
            if (queryDepth == 0) {
              throw referenceError("current", current.pos());
            }
          }

          @Override
          protected void visit(Ast.Ordinal ordinal) {
            if (queryDepth == 0) {
              throw referenceError("ordinal", ordinal.pos());
            }
          }

          @Override
          protected void visit(Ast.From from) {
            nested(from.steps);
          }

          @Override
          protected void visit(Ast.Exists exists) {
            nested(exists.steps);
          }

          @Override
          protected void visit(Ast.Forall forall) {
            nested(forall.steps);
          }

          private void nested(List<Ast.FromStep> steps) {
            ++queryDepth;
            steps.forEach(this::accept);
            --queryDepth;
          }

          @Override
          protected void visit(Ast.Let let) {
            final Set<String> added = addShadow(declNames(let.decls));
            super.visit(let);
            shadowed.removeAll(added);
          }

          @Override
          protected void visit(Ast.Fn fn) {
            fn.matchList.forEach(this::matchScope);
          }

          @Override
          protected void visit(Ast.Case kase) {
            kase.exp.accept(this);
            kase.matchList.forEach(this::matchScope);
          }

          private void matchScope(Ast.Match match) {
            final Set<String> added = addShadow(patNames(match.pat));
            match.exp.accept(this);
            shadowed.removeAll(added);
          }

          /**
           * Adds names to {@link #shadowed} and returns those that were not
           * already present (so the caller can remove exactly those).
           */
          private Set<String> addShadow(Set<String> names) {
            names.removeAll(shadowed);
            shadowed.addAll(names);
            return names;
          }

          private RuntimeException referenceError(String name, Pos pos) {
            return new CompileException(
                format(
                    "join source must not reference '%s' "
                        + "(right and full joins must be independent)",
                    name),
                false,
                pos);
          }
        });
  }

  private static Set<String> patNames(Ast.Pat pat) {
    final Set<String> set = new HashSet<>();
    addPatNames(pat, set);
    return set;
  }

  private static void addPatNames(Ast.Pat pat, Set<String> set) {
    if (pat instanceof Ast.IdPat) {
      set.add(((Ast.IdPat) pat).name);
    } else if (pat instanceof Ast.AsPat) {
      set.add(((Ast.AsPat) pat).id.name);
    }
    pat.forEachArg((subPat, i) -> addPatNames(subPat, set));
  }

  private static Set<String> declNames(List<Ast.Decl> decls) {
    final Set<String> set = new HashSet<>();
    for (Ast.Decl decl : decls) {
      if (decl instanceof Ast.ValDecl) {
        for (Ast.ValBind valBind : ((Ast.ValDecl) decl).valBinds) {
          addPatNames(valBind.pat, set);
        }
      } else if (decl instanceof Ast.FunDecl) {
        for (Ast.FunBind funBind : ((Ast.FunDecl) decl).funBinds) {
          for (Ast.FunMatch funMatch : funBind.matchList) {
            set.add(funMatch.name);
          }
        }
      }
    }
    return set;
  }

  private Sequence argTerm(Term... args) {
    return unifier.apply(ARG_TY_CON, args);
  }

  private Triple deduceYieldStepType(
      Ast.Yield yield,
      Triple p,
      PairList<Ast.Id, Variable> fieldVars,
      List<Ast.FromStep> steps2) {
    final Variable v6 = unifier.variable();
    final Ast.Exp yieldExp2 = deduceYieldType(p.e, yield.exp, v6);
    steps2.add(yield.copy(yieldExp2));
    final TypeEnvHolder envs = new TypeEnvHolder(p.root);

    // Output is ordered iff input is ordered. Yield behaves just like a
    // 'map' function with these overloaded forms:
    //   map: 'a -> 'b -> 'a list -> 'b list
    //   map: 'a -> 'b -> 'a bag -> 'b bag
    final Variable c6 = unifier.variable();
    sameOrderedness(c6, v6, requireNonNull(p.c), p.v);

    final Ast.Exp yieldExp3 = letBody(yieldExp2);
    if (yield.binder == null && yieldExp3.op == Op.RECORD) {
      final Ast.Record record2 = (Ast.Record) yieldExp3;
      final NavigableMap<String, Variable> fields = modifiedFields.get(record2);
      if (fields != null) {
        // A record with modifiers; its fields are the ones they produced.
        fieldVars.clear();
        fields.forEach(
            (label, t) -> {
              fieldVars.add(ast.id(Pos.ZERO, label), t);
              envs.bind(label, t);
            });
      } else if (record2.base == null) {
        final Term term = map.get(yieldExp3);
        if (term instanceof Sequence) {
          final Sequence sequence = (Sequence) term;
          fieldVars.clear();
          forEach(
              record2.args.leftList(),
              sequence.terms,
              (id, t) -> {
                fieldVars.add(id, toVariable(t));
                envs.bind(id.name, t);
              });
        }
      }
      // A record whose modifiers could not be applied has no fields to bind;
      // it will be deduced again, or the attempt will end in an error.
    } else {
      final Ast.Id label = getLabel(yield.binder, yield.exp);
      envs.bind(label.name, v6);
      fieldVars.clear();
      fieldVars.add(label, v6);
    }
    return Triple.of(p.root, envs.typeEnv, v6, c6);
  }

  /**
   * Returns the body of a chain of {@code let} expressions; {@code exp} itself
   * if it is not a {@code let}.
   *
   * <p>A {@code yield} step binds the fields of the record it yields, and a
   * {@code let} the user wrote in between does not change that.
   *
   * <p>{@link Resolver} applies the same test to the same tree, so that the
   * bindings it creates for the step are the ones deduced here.
   */
  static Ast.Exp letBody(Ast.Exp exp) {
    while (exp.op == Op.LET) {
      exp = ((Ast.Let) exp).exp;
    }
    return exp;
  }

  /** Derives the row label. */
  private static Ast.Id getLabel(
      Ast.@Nullable Id binder, Ast.@Nullable Exp exp) {
    if (binder != null) {
      // A binder ("yield r = e" or "yieldAll r in e") names the whole row 'r'.
      return binder;
    }
    if (exp != null) {
      final String implicitLabelOpt = ast.implicitLabelOpt(exp);
      if (implicitLabelOpt != null) {
        // In "yield a.b" the row is implicitly named "b".
        return ast.id(Pos.ZERO, implicitLabelOpt);
      }
    }
    // Otherwise the label is "current".
    return ast.id(Pos.ZERO, requireNonNull(Op.CURRENT.opName));
  }

  /**
   * Deduces the type of a {@code yieldAll} step.
   *
   * <p>"yieldAll e" evaluates the collection-valued expression "e" for each
   * input row and emits each of its elements, flattening the result -- the
   * relational equivalent of flatMap (monadic bind). It is type-checked here as
   * a first-class step, so that "ordinal" and "current" resolve against the
   * input row and a type error points at "e" itself; it is lowered to a scan
   * followed by a yield in {@link Resolver}. Flatten semantics: the prior
   * bindings are dropped and each element of "e" becomes a row, visible
   * downstream as "current".
   */
  private Triple deduceYieldAllStepType(
      Ast.YieldAll yieldAll,
      Triple p,
      PairList<Ast.Id, Variable> fieldVars,
      List<Ast.FromStep> steps) {
    final Variable elem = unifier.variable();
    final Variable c0 = unifier.variable();
    final Ast.Exp exp = deduceExpType(p.e, yieldAll.exp, c0);
    reg(yieldAll.exp, c0);
    // "e" must evaluate to a list or a bag (of element type "elem").
    isCollectionOf(c0, elem);
    // The output is a list if both the input and "e" are lists, and a bag if
    // either is a bag -- the same rule as a comma-join scan.
    final Variable c = unifier.variable();
    meetCollections(
        requireNonNull(p.c),
        unifier.variable(),
        c0,
        unifier.variable(),
        c,
        elem);
    steps.add(yieldAll.copy(exp));
    final TypeEnvHolder envs = new TypeEnvHolder(p.root);
    final Ast.Id label = getLabel(yieldAll.binder, null);
    envs.bind(label.name, elem);
    fieldVars.clear();
    fieldVars.add(label, elem);
    return Triple.of(p.root, envs.typeEnv, elem, c);
  }

  private Triple deduceGroupStepType(
      Ast.Group group,
      Triple p,
      PairList<Ast.Id, Variable> fieldVars,
      List<Ast.FromStep> steps) {
    validateGroup(group);
    final PairList<String, Term> bindings = PairList.of();
    fieldVars.clear();

    Ast.Record key = group.key();
    final PairList<Ast.Id, Ast.Exp> groupExps = PairList.of();
    key.args.forEach(
        (id, exp) -> {
          final Variable v7 = unifier.variable();
          final Ast.Exp exp2 = deduceExpType(p.e, exp, v7);
          reg(id, v7);
          bindings.add(id.name, v7);
          fieldVars.add(id, v7);
          groupExps.add(id, exp2);
        });

    final Ast.Record compute = group.compute();
    final PairList<Ast.Id, Ast.Exp> args2;
    try {
      computeStack.add(group, p);
      args2 = deduceComputeTypes(compute, p, fieldVars, bindings);
    } finally {
      computeStack.remove(computeStack.size() - 1);
    }

    final Ast.Exp group2;
    if (groupExps.size() == 1 && group.isAtom()) {
      group2 = groupExps.right(0);
    } else {
      group2 = key.copy(key.base, groupExps);
    }
    final Ast.Exp compute2 =
        args2.size() == 1 && group.isAtom()
            ? args2.right(0)
            : compute.copy(compute.base, args2.immutable());

    final Variable v2 = fieldVar(fieldVars, group.isAtom());
    if (group.binder != null) {
      // A binder ("group g = {..} compute {..}") names the whole group row
      // (keys and computed fields) 'g', an atom; expose only 'g' downstream.
      bindings.clear();
      bindings.add(group.binder.name, v2);
      fieldVars.clear();
      fieldVars.add(group.binder, v2);
    }
    if (group.op == Op.GROUP) {
      steps.add(group.copy(group2, compute2));

      // Output is ordered iff input is ordered.
      final Variable c2 = unifier.variable();
      sameOrderedness(c2, v2, requireNonNull(p.c), p.v);
      return Triple.of(p.root, p.root.bindAll(bindings), v2, c2);
    } else {
      steps.add(((Ast.Compute) group).copy(compute2));
      return Triple.singleton(p.root, p.root.bindAll(bindings), v2);
    }
  }

  private PairList<Ast.Id, Ast.Exp> deduceComputeTypes(
      Ast.Record compute,
      Triple p,
      PairList<Ast.Id, Variable> fieldVars,
      PairList<String, Term> bindings) {
    final PairList<Ast.Id, Ast.Exp> args2 = PairList.of();
    // 'elements' is in scope only within the 'compute' clause; bind it in the
    // local environments here rather than in 'bindings', so that it does not
    // leak into the step's output environment (which would let 'elements' be
    // referenced, and crash, in a following step such as 'yield').
    final Term elementsTerm = requireNonNull(p.c);
    final TypeEnv groupEnv =
        p.root.bindAll(bindings).bind(BuiltIn.Z_ELEMENTS.mlName, elementsTerm);
    compute.args.forEach(
        (id, exp) -> {
          final Variable v8 = unifier.variable();
          reg(id, v8);
          final Ast.Exp exp2;
          final AggFrame aggFrame =
              new AggFrame(
                  p.withEnv(
                      p.e
                          .bindAll(bindings)
                          .bind(BuiltIn.Z_ELEMENTS.mlName, elementsTerm)));
          try {
            aggregateTripleStack.push(aggFrame);
            exp2 = deduceExpType(groupEnv, exp, v8);
          } finally {
            aggregateTripleStack.pop();
          }
          bindings.add(id.name, v8);
          fieldVars.add(id, v8);
          args2.add(id, exp2);
          reg(exp2, v8);
        });
    return args2;
  }

  /**
   * Desugars a {@link Ast.RangeList} into {@code Range.flatten [...]} where
   * each item becomes a {@code Range} constructor application ({@code POINT e},
   * {@code CLOSED (lo, hi)}, etc.), then type-resolves the desugared form.
   */
  private Ast.Exp deduceRangeListType(
      TypeEnv e, Ast.RangeList rangeList, Variable v) {
    final Pos pos = rangeList.pos();
    final List<Ast.Exp> rangeExps = new ArrayList<>(rangeList.items.size());
    for (Ast.RangeListItem item : rangeList.items) {
      rangeExps.add(rangeItemToExp(pos, item));
    }
    final Ast.Exp flattenFn =
        ast.apply(ast.recordSelector(pos, "flatten"), ast.id(pos, "Range"));
    final Ast.Exp call = ast.apply(flattenFn, ast.list(pos, rangeExps));
    return deduceExpType(e, call, v);
  }

  /**
   * Converts one {@link Ast.RangeListItem} to a {@code Range} constructor
   * application.
   */
  private static Ast.Exp rangeItemToExp(Pos pos, Ast.RangeListItem item) {
    switch (item.kind) {
      case POINT:
        return ast.apply(ast.id(pos, "POINT"), item.lo());
      case CLOSED:
        return ast.apply(
            ast.id(pos, "CLOSED"),
            ast.tuple(pos, ImmutableList.of(item.lo(), item.hi())));
      case CLOSED_OPEN:
        return ast.apply(
            ast.id(pos, "CLOSED_OPEN"),
            ast.tuple(pos, ImmutableList.of(item.lo(), item.hi())));
      case OPEN_CLOSED:
        return ast.apply(
            ast.id(pos, "OPEN_CLOSED"),
            ast.tuple(pos, ImmutableList.of(item.lo(), item.hi())));
      case OPEN:
        return ast.apply(
            ast.id(pos, "OPEN"),
            ast.tuple(pos, ImmutableList.of(item.lo(), item.hi())));
      case AT_LEAST:
        return ast.apply(ast.id(pos, "AT_LEAST"), item.lo());
      case GREATER_THAN:
        return ast.apply(ast.id(pos, "GREATER_THAN"), item.lo());
      case AT_MOST:
        return ast.apply(ast.id(pos, "AT_MOST"), item.hi());
      case LESS_THAN:
        return ast.apply(ast.id(pos, "LESS_THAN"), item.hi());
      case ALL:
        return ast.id(pos, "ALL");
      default:
        throw new AssertionError(item.kind);
    }
  }

  /** Deduces a record constructor expression's type. */
  private Ast.Exp deduceRecordType(TypeEnv e, Ast.Record record0, Variable v) {
    final Ast.Record record = record0.validate();

    if (record.base == null) {
      final NavigableMap<String, Term> labelTypes = new TreeMap<>();
      final PairList<Ast.Id, Ast.Exp> map = PairList.of();
      deduceFieldTypes(e, record.sortedArgs(), labelTypes::put, map::add);
      return reg(record.copy(null, map), v, recordTerm(labelTypes));
    }

    // A record with modifiers is typed as it is written, but only once we know
    // which fields its base has. Resolver turns it into the 'let's it means.
    final OperandMap operands = deduceOperands(e, record);
    if (!operands.isComplete()) {
      return deduceUnresolvedRecordType(e, record, operands, v);
    }
    return deduceModifiedRecordType(e, record, operands, v);
  }

  /**
   * Deduces the type of a record whose modifiers cannot be applied yet, because
   * the fields of the base (or of the argument of an {@code all} modifier) are
   * not known.
   *
   * <p>Deduces the modifiers' expressions -- in the enclosing environment,
   * because without the field names there is nothing to shadow them -- so that
   * the checks that run after unification see a tree in which every expression
   * has a type. The record's own type is left unconstrained: if a later attempt
   * does not resolve it, {@link #checkRecordModifiers} reports an unresolved
   * flex record.
   */
  private Ast.Exp deduceUnresolvedRecordType(
      TypeEnv e, Ast.Record record, OperandMap operands, Variable v) {
    final List<Ast.Modifier> modifiers =
        transformEager(
            record.modifiers,
            modifier -> deduceModifierTypes(e, modifier, operands));
    final Ast.Record record2 =
        record.copy(
            operands.exp(requireNonNull(record.base)),
            ImmutableList.of(),
            modifiers);
    unresolvedRecords.add(record2);
    return reg(record2, v);
  }

  /**
   * Deduces the types of the expressions of a modifier whose record could not
   * be resolved. An {@code all} modifier's argument has been deduced already,
   * as an operand; the expressions an assignment gives have not.
   */
  private Ast.Modifier deduceModifierTypes(
      TypeEnv e, Ast.Modifier modifier, OperandMap operands) {
    switch (modifier.op) {
      case ASSIGN_MODIFIER:
        final Ast.AssignModifier assign = (Ast.AssignModifier) modifier;
        final PairList<Ast.Id, Ast.Exp> args = PairList.of();
        assign.args.forEach(
            (id, exp) ->
                args.add(id, deduceExpType(e, exp, unifier.variable())));
        return assign.copy(args);

      case ALL_MODIFIER:
        final Ast.AllModifier all = (Ast.AllModifier) modifier;
        return all.copy(operands.exp(all.exp));

      default:
        // The arguments of 'rename' and 'remove' are labels, not expressions.
        return modifier;
    }
  }

  /**
   * Deduces the operands of a record with modifiers: its base, and the argument
   * of each of its {@code all} modifiers.
   *
   * <p>Each is deduced in the enclosing environment -- an operand is outside
   * every modifier, and so sees none of their fields -- and its field names are
   * looked up, because a modifier cannot be applied until they are known.
   *
   * <p>A name that is unknown now may become known when the type of the
   * expression is unified with something concrete -- as when a lambda's
   * parameter type is settled by a call further down the declaration. An action
   * then records the names and bumps {@link #fieldsLearned}, and the
   * declaration is deduced again.
   */
  private OperandMap deduceOperands(TypeEnv e, Ast.Record record) {
    final List<Ast.Exp> operandExps = new ArrayList<>();
    operandExps.add(requireNonNull(record.base));
    record.modifiers.forEach(
        modifier -> {
          if (modifier instanceof Ast.AllModifier) {
            operandExps.add(((Ast.AllModifier) modifier).exp);
          }
        });

    final Map<Ast.Exp, Operand> operands = new IdentityHashMap<>();
    final PairList<Ast.Exp, Variable> unknown = PairList.of();
    for (Ast.Exp exp : operandExps) {
      final Variable v = unifier.variable();
      final Ast.Exp exp2 = deduceExpType(e, exp, v);
      final List<String> names = fieldNames.get(exp);
      if (names == null) {
        operands.put(exp, new Operand(exp2, v, null, ImmutableList.of()));
        unknown.add(exp, v);
      } else {
        final List<Ast.Fn> checks =
            fieldChecks.getOrDefault(exp, ImmutableList.of());
        operands.put(exp, new Operand(exp2, v, names, checks));
      }
    }
    if (!unknown.isEmpty()) {
      // Solve the constraints accumulated so far. As in bindDeclGeneralized,
      // the solve is local and side-effect free, so we can run it as often as
      // we like.
      final Substitution substitution = solve();
      unknown.forEach(
          (exp, variable) -> {
            final Term resolved =
                substitution == null ? null : substitution.resolve(variable);
            if (resolved == null) {
              return;
            }
            final List<String> names = termFieldNames(resolved);
            if (names != null) {
              final List<Ast.Fn> checks = termChecks(resolved);
              fieldNames.put(exp, names);
              fieldChecks.put(exp, checks);
              operands.put(
                  exp,
                  requireNonNull(operands.get(exp)).withFields(names, checks));
            } else {
              actionMap.put(
                  variable,
                  (v0, t, substitution2, termPairs) -> rememberFields(exp, t));
            }
          });
    }
    return new OperandMap(operands);
  }

  /**
   * Records the field names of an expression whose type has just become known,
   * and asks for the declaration to be deduced again, so that the modifiers
   * that need them can be applied.
   */
  private void rememberFields(Ast.Exp exp, Term t) {
    final List<String> names = termFieldNames(t);
    if (names != null && fieldNames.putIfAbsent(exp, names) == null) {
      fieldChecks.put(exp, termChecks(t));
      ++fieldsLearned;
    }
  }

  /**
   * Returns the field names of a record or tuple term, otherwise null.
   *
   * <p>{@code unit} is the record with no fields -- {@code recordTerm} maps
   * {@code {}} onto it -- so its field names are the empty list, not null. Were
   * it null, {@code {{} extend i = 1}} would never be applied, and would end as
   * an unresolved flex record.
   */
  private static @Nullable List<String> termFieldNames(Term t) {
    t = unaliasTerm(t);
    if (!(t instanceof Sequence)) {
      return null;
    }
    final Sequence sequence = (Sequence) t;
    if (sequence.operator.equals(PrimitiveType.UNIT.moniker)) {
      return ImmutableList.of();
    }
    return fieldList(sequence);
  }

  /**
   * Solves the constraints accumulated so far, or returns null if they have no
   * solution.
   */
  private @Nullable Substitution solve() {
    final List<TermTerm> termPairs = new ArrayList<>();
    terms.forEach(tv -> termPairs.add(new TermTerm(tv.term, tv.variable)));
    final Result result =
        unifier.unify(termPairs, actionMap, constraints, Tracers.nullTracer());
    return result instanceof Substitution ? (Substitution) result : null;
  }

  /**
   * Returns the conditions a term carries, from every alias it is wrapped in.
   *
   * <p>A type may be an alias for an alias, and each layer may constrain, so
   * they are collected from the outside in, down to the type the aliases
   * abbreviate.
   */
  private List<Ast.Fn> termChecks(Term t) {
    final List<Ast.Fn> checks = new ArrayList<>();
    while (t instanceof Sequence && isAliasTerm((Sequence) t)) {
      final Sequence sequence = (Sequence) t;
      final String name = aliasTermName(sequence);
      final List<Ast.Fn> named = unnamedChecks.get(name);
      if (named != null) {
        checks.addAll(named);
      } else {
        final Type type = typeSystem.lookupOpt(name);
        if (type instanceof AliasType) {
          checks.addAll(((AliasType) type).checks);
        }
      }
      t = sequence.terms.get(0);
    }
    return checks;
  }

  /**
   * Deduces the type of a record with modifiers, applying each modifier to the
   * record the one before it produced.
   *
   * <p>The record is typed as it is written. Nothing is desugared here: {@link
   * Resolver} builds the {@code let}s the modifiers mean, once the types are
   * settled. Desugaring first would lose the type of the record being modified,
   * because a destructuring pattern meets its alias with a record term, which
   * head-reduces.
   *
   * <p>Each modifier sees the fields of the record it is applied to, which
   * shadow the enclosing environment, so that {@code {r replace i = j, j = i}}
   * means what it looks like; and the assignments of one modifier are
   * simultaneous, because each reads the fields as they were before that
   * modifier. An operand -- the base, or the argument of an {@code all}
   * modifier -- is outside every modifier, and sees no fields at all.
   *
   * <p>If every modifier leaves the record's shape alone, the result claims the
   * base's type, rather than a record assembled from the fields, so that a
   * derived schema keeps the conditions the schema it derives from carries. The
   * assembled record is what an assignment weakens a field to, and is the type
   * this claim will be checked against.
   *
   * <p>A modifier that does change the shape gives a record the base's name no
   * longer fits, but the base's conditions need not all be lost with it: one
   * that depends only on fields the modifier left alone is carried over, and
   * the result is a checked type that has no name. Nothing is checked -- every
   * value carried over was checked when it was put there.
   */
  private Ast.Exp deduceModifiedRecordType(
      TypeEnv e, Ast.Record record, OperandMap operands, Variable v) {
    final Ast.Exp base = requireNonNull(record.base);
    NavigableMap<String, Variable> fields0 = fieldVariables(operands, base);
    final List<Ast.Modifier> modifiers = new ArrayList<>();
    List<Ast.Fn> checks = operands.checks(base);
    boolean claims = true;
    for (Ast.Modifier modifier : record.modifiers) {
      final NavigableMap<String, Variable> fields = fields0;
      final NavigableMap<String, Variable> allFields =
          modifier instanceof Ast.AllModifier
              ? fieldVariables(operands, ((Ast.AllModifier) modifier).exp)
              : null;
      final PairList<String, RecordModifiers.Source> sources =
          RecordModifiers.apply(
              modifier,
              ImmutableList.copyOf(fields.keySet()),
              allFields == null
                  ? null
                  : ImmutableList.copyOf(allFields.keySet()));

      claims &= RecordModifiers.preserves(sources, fields.keySet());
      checks = inheritChecks(checks, sources);

      final TypeEnv e2 = bindFields(e, fields);
      final NavigableMap<String, Variable> fields2 =
          new TreeMap<>(RecordType.ORDERING);
      final Map<Ast.Exp, Ast.Exp> assigned = new IdentityHashMap<>();
      sources.forEach(
          (label, source) ->
              fields2.put(
                  label,
                  sourceVariable(
                      e2, label, source, fields, allFields, assigned)));
      modifiers.add(copyModifier(e2, modifier, operands, assigned));
      fields0 = fields2;
    }
    final Ast.Record record2 =
        record.copy(operands.exp(base), ImmutableList.of(), modifiers);
    modifiedFields.put(record2, fields0);
    return reg(
        record2, v, modifiedTerm(e, operands, base, fields0, checks, claims));
  }

  /**
   * Returns the type of a modified record: the base's, if the modifiers left
   * its shape alone; otherwise a record assembled from the fields, carrying
   * whichever of the base's conditions were carried over.
   */
  private Term modifiedTerm(
      TypeEnv e,
      OperandMap operands,
      Ast.Exp base,
      NavigableMap<String, Variable> fields,
      List<Ast.Fn> checks,
      boolean claims) {
    if (claims) {
      return operands.variable(base);
    }
    final Term recordTerm = recordTerm(fields);
    if (checks.isEmpty()) {
      return recordTerm;
    }
    // The conditions were written for the record the modifiers were applied
    // to, so they are typed again here, against the record they produced.
    final List<Ast.Fn> checks2 = deduceChecks(e, recordTerm, checks);
    final String name = unnamedCheckName(checks2);
    unnamedChecks.put(name, checks2);
    return aliasTerm(name, recordTerm, ImmutableList.of());
  }

  /**
   * Returns the conditions that survive a modifier, rewritten for the record it
   * produced.
   *
   * <p>A field the modifier kept is still there, under whatever label it kept
   * it at; one it assigned to holds a value that was never shown to satisfy
   * anything, and one it removed is not there at all. So a condition is carried
   * over if it depends only on fields that were kept, and is rewritten to name
   * them as the result names them.
   */
  private List<Ast.Fn> inheritChecks(
      List<Ast.Fn> checks, PairList<String, RecordModifiers.Source> sources) {
    if (checks.isEmpty()) {
      return checks;
    }
    final Map<String, String> fields = new LinkedHashMap<>();
    sources.forEach(
        (label, source) -> {
          if (source instanceof RecordModifiers.Kept) {
            fields.put(((RecordModifiers.Kept) source).field, label);
          }
        });
    final List<Ast.Fn> checks2 = new ArrayList<>();
    for (Ast.Fn check : checks) {
      final Ast.Fn check2 = Conditions.inherit(typeSystem, check, fields);
      if (check2 != null) {
        checks2.add(check2);
      }
    }
    return checks2;
  }

  /**
   * Returns a copy of a modifier whose expressions have been deduced.
   *
   * <p>A verb that skips a label leaves the expression it was given with
   * nothing to assign it to. It is deduced all the same, so that every
   * expression in the tree has a type when the checks that follow unification
   * walk it.
   */
  private Ast.Modifier copyModifier(
      TypeEnv e,
      Ast.Modifier modifier,
      OperandMap operands,
      Map<Ast.Exp, Ast.Exp> assigned) {
    switch (modifier.op) {
      case ASSIGN_MODIFIER:
        final Ast.AssignModifier assign = (Ast.AssignModifier) modifier;
        final PairList<Ast.Id, Ast.Exp> args = PairList.of();
        assign.args.forEach(
            (id, exp) -> {
              final Ast.Exp exp2 = assigned.get(exp);
              args.add(
                  id,
                  exp2 != null
                      ? exp2
                      : deduceExpType(e, exp, unifier.variable()));
            });
        return assign.copy(args);

      case ALL_MODIFIER:
        final Ast.AllModifier all = (Ast.AllModifier) modifier;
        return all.copy(operands.exp(all.exp));

      default:
        // The arguments of 'rename' and 'remove' are labels, not expressions.
        return modifier;
    }
  }

  /**
   * Returns the variable for the type of one field of a modified record, and
   * deduces the expression that gives its value, if it has one.
   *
   * <p>An assigned value is deduced against the variable of the field it
   * assigns to, rather than against one of its own, which is what makes an
   * assignment preserve the field's type. {@code lenient} says not to, and then
   * the field takes the value's type instead.
   */
  private Variable sourceVariable(
      TypeEnv e,
      String label,
      RecordModifiers.Source source,
      NavigableMap<String, Variable> fields,
      @Nullable NavigableMap<String, Variable> allFields,
      Map<Ast.Exp, Ast.Exp> assigned) {
    if (source instanceof RecordModifiers.Kept) {
      return requireNonNull(fields.get(((RecordModifiers.Kept) source).field));
    }
    if (source instanceof RecordModifiers.Taken) {
      final RecordModifiers.Taken taken = (RecordModifiers.Taken) source;
      final Variable v =
          requireNonNull(requireNonNull(allFields).get(taken.field));
      if (!taken.sameType) {
        return v;
      }
      // The field keeps its type, and the value taken from the 'all' argument
      // must have it.
      return equiv(requireNonNull(fields.get(label)), v);
    }
    final RecordModifiers.Assigned assign = (RecordModifiers.Assigned) source;
    final Variable v =
        assign.sameType
            ? requireNonNull(fields.get(label))
            : unifier.variable();
    assigned.put(assign.exp, deduceExpType(e, assign.exp, v));
    return v;
  }

  /**
   * Returns a variable for the type of each field of a record operand.
   *
   * <p>The fields are read out of the operand's term by an action, rather than
   * by unifying that term with a record of variables. Unifying would meet an
   * alias with a plain record, and erase it, which is how the type of a record
   * being modified used to be lost.
   */
  private NavigableMap<String, Variable> fieldVariables(
      OperandMap operands, Ast.Exp exp) {
    final NavigableMap<String, Variable> fields =
        new TreeMap<>(RecordType.ORDERING);
    operands
        .fieldNames(exp)
        .forEach(name -> fields.put(name, unifier.variable()));
    actionMap.put(
        operands.variable(exp),
        (v, t, substitution, termPairs) ->
            fields.forEach(
                (name, vField) -> {
                  final Term fieldType = lookupField(t, name, substitution);
                  if (fieldType != null) {
                    termPairs.accept(substitution.resolve(vField), fieldType);
                  }
                }));
    return fields;
  }

  /** Binds the fields of a record, so that a modifier can refer to them. */
  private static TypeEnv bindFields(
      TypeEnv e, NavigableMap<String, Variable> fields) {
    TypeEnv e2 = e;
    for (Map.Entry<String, Variable> field : fields.entrySet()) {
      e2 = e2.bind(field.getKey(), field.getValue());
    }
    return e2;
  }

  private void deduceFieldTypes(
      TypeEnv e,
      SortedMap<Ast.Id, Ast.Exp> args,
      BiConsumer<String, Term> labelTypes,
      BiConsumer<Ast.Id, Ast.Exp> map) {
    args.forEach(
        (id, exp) -> {
          final Variable vArg = unifier.variable();
          final Ast.Exp e2 = deduceExpType(e, exp, vArg);
          labelTypes.accept(id.name, vArg);
          map.accept(id, e2);
        });
  }

  /**
   * Validates a {@code Group}. Throws if there are duplicate names among the
   * keys and aggregates (including among the labels that are generated
   * implicitly).
   */
  private void validateGroup(Ast.Group group) {
    final List<String> names = new ArrayList<>();
    if (!group.isAtom()) {
      // If either group or compute is an atom, check that a label can be
      // derived.
      if (!(group.group instanceof Ast.Record)) {
        String label = ast.implicitLabelOpt(group.group);
        if (label == null) {
          throw new TypeException(
              "cannot derive label for group expression", group.group.pos());
        }
      }
      if (group.aggregate != null && !(group.aggregate instanceof Ast.Record)) {
        String label = ast.implicitLabelOpt(group.aggregate);
        if (label == null) {
          throw new TypeException(
              "cannot derive label for compute expression",
              group.aggregate.pos());
        }
      }

      // Having checked that atom expressions can derive labels, we can call
      // group.key() and group.compute() and be assured that they are the
      // synthetic "_group" and "_compute" labels will not appear.
      final Ast.Record groupRecord = group.key();
      final Ast.Record aggregateRecord = group.compute();
      final Set<String> seen = new HashSet<>();
      final List<Ast.Id> ids = new ArrayList<>();
      groupRecord.args.forEach((id, e) -> ids.add(id));
      aggregateRecord.args.forEach((id, e) -> ids.add(id));
      for (Ast.Id id : ids) {
        if (!seen.add(id.name)) {
          // The id's position is the label if it is explicit (e.g. 'a' in
          // 'compute {a = sum over e.y}'), or the field expression if the
          // label is implicit (e.g. 'sum over e.y' in 'compute sum over e.y'),
          // because AstBuilder.implicitLabel synthesizes the id with the
          // expression's position.
          throw new TypeException(
              "duplicate field name '" + id.name + "' in group", id.pos());
        }
      }
    }
  }

  /**
   * Validates an {@code Order}. Warns if asked so sort on a record expression
   * where the fields are not in alphabetical order.
   */
  private Ast.Order validateOrder(Ast.Order order) {
    Ast.Exp exp2 =
        order.exp.accept(
            new Shuttle(typeSystem) {
              @Override
              protected Ast.Exp visit(Ast.Record record0) {
                final Ast.Record record = record0.validate();
                final List<Pos> positions =
                    transformEager(
                        record.args.toImmutableSortedMap().values(),
                        e -> e.pos());
                if (!Ordering.from(Pos::compare).isOrdered(positions)) {
                  String message =
                      "Sorting on a record whose fields are not in "
                          + "alphabetical order. Sort order may not be what "
                          + "you expect.";
                  warningConsumer.accept(
                      new CompileException(message, true, record.pos()));
                }
                return super.visit(record);
              }
            });
    return order.copy(exp2);
  }

  private Variable fieldVar(
      PairList<Ast.Id, Variable> fieldVars, boolean atom) {
    switch (fieldVars.size()) {
      case 0:
        return toVariable(toTerm(PrimitiveType.UNIT));
      case 1:
        if (atom) {
          return fieldVars.right(0);
        }
        // fall through
      default:
        final TreeMap<String, Variable> map = new TreeMap<>();
        fieldVars.forEach((k, v) -> map.put(k.name, v));
        Term term = recordTerm(map);
        return equiv(unifier.variable(), term);
    }
  }

  /**
   * Handles an {@link Ast.Apply} node, intercepting the pattern {@code
   * Apply(Apply(RecordSelector(name), receiverExpr), arg)} that the parser
   * emits for {@code receiverExpr.name arg} when {@code receiverExpr} is a bare
   * identifier (because the {@code eIsId} guard in the parser suppresses the
   * atom-arg LOOKAHEAD for bare-identifier receivers).
   *
   * <p>When the receiver is a non-record value and {@code name} is a method,
   * the apply is desugared into an equivalent {@link Ast.PostfixApp} and
   * dispatched to {@link #deducePostfixAppType}.
   *
   * <p>Otherwise, the call is forwarded to {@link #deduceApplyType}.
   */
  private Ast.Exp deduceApplyOrPostfixType(
      TypeEnv e, Ast.Apply apply, Variable v) {
    // Pattern: Apply(Apply(RecordSelector(name), Id(receiver)), arg)
    if (apply.fn instanceof Ast.Apply) {
      final Ast.Apply fnApply = (Ast.Apply) apply.fn;
      if (fnApply.fn instanceof Ast.RecordSelector
          && fnApply.arg instanceof Ast.Id) {
        final String name = ((Ast.RecordSelector) fnApply.fn).name;
        final Ast.Id receiverId = (Ast.Id) fnApply.arg;
        final Type receiverType = e.getTypeOpt(receiverId.name);
        // Intercept only when the receiver is a known non-record type and
        // 'name' is a method.
        if (receiverType != null
            && !(receiverType instanceof RecordType)
            && (!BuiltIn.BY_METHOD_NAME.get(name).isEmpty()
                || methodNames.contains(name) && e.has(name))) {
          return deducePostfixAppType(
              e, ast.postfixApp(apply.pos(), receiverId, name, apply.arg), v);
        }
      }
    }
    return deduceApplyType(e, apply, v);
  }

  private Ast.Apply deduceApplyType(TypeEnv e, Ast.Apply apply, Variable v) {
    final Variable vFn = unifier.variable();
    final Variable vArg = unifier.variable();
    Term term1 = fnTerm(vArg, v);
    equiv(vFn, term1);
    final Ast.Exp arg2;
    if (apply.arg instanceof Ast.RecordSelector) {
      // "apply" is "f #field" and has type "v";
      // "f" has type "vArg -> v" and also "vFn";
      // "#field" has type "vArg" and also "vRec -> vField".
      // When we resolve "vRec" we can then deduce "vField".
      final Variable vRec = unifier.variable();
      final Variable vField = unifier.variable();
      deduceRecordSelectorType((Ast.RecordSelector) apply.arg, vRec, vField);
      arg2 = reg(apply.arg, vArg, fnTerm(vRec, vField));
    } else {
      arg2 = deduceExpType(e, apply.arg, vArg);
    }

    final Ast.Exp fn2;
    if (apply.fn instanceof Ast.RecordSelector) {
      // "apply" is "#field arg" and has type "v";
      // "#field" has type "vArg -> v";
      // "arg" has type "vArg".
      // When we resolve "vArg" we can then deduce "v".
      fn2 = deduceRecordSelectorType((Ast.RecordSelector) apply.fn, vArg, v);
    } else {
      fn2 = deduceApplyFnType(e, apply.fn, vFn, vArg, v);
    }

    if (fn2 instanceof Ast.Id) {
      final BuiltIn builtIn = BuiltIn.BY_ML_NAME.get(((Ast.Id) fn2).name);
      if (builtIn != null && builtIn.preferredType != null) {
        preferredTypes.add(v, builtIn.preferredType);
        // '+', '-', '*', '~', 'abs', 'div' and 'mod' are the operators whose
        // result has the type of their operands, and each of them computes a
        // value the operands' type has not been shown to contain. So the
        // result drops whatever condition the operands carry.
        erasedVariables.add(v);
      }
    }
    return reg(apply.copy(fn2, arg2), v);
  }

  /**
   * Deduces the type of a postfix method call {@code x.f ()} or {@code x.f
   * arg}, desugaring to a regular function application.
   *
   * <p>For example:
   *
   * <ul>
   *   <li>{@code xs.length ()} &rarr; {@code length xs}
   *   <li>{@code xs.drop n} &rarr; {@code List.drop (xs, n)}
   *   <li>{@code s.size ()} &rarr; {@code size s}
   * </ul>
   */
  private Ast.Exp deducePostfixAppType(
      TypeEnv e, Ast.PostfixApp postfixApp, Variable v) {
    final String name = postfixApp.methodName;
    final Pos pos = postfixApp.pos();

    // If the receiver is an identifier that names a record/structure containing
    // field 'name', treat this as a field projection + application rather than
    // a postfix call.  This preserves existing syntax such as
    // {@code String.size "hello"} and {@code Sys.set ("x", 1)}.
    if (postfixApp.receiver instanceof Ast.Id) {
      final Type receiverType =
          e.getTypeOpt(((Ast.Id) postfixApp.receiver).name);
      if (receiverType instanceof RecordType
          && ((RecordType) receiverType).argNameTypes.containsKey(name)) {
        return deduceFieldProjectionApp(e, postfixApp, v);
      }
    }

    // Collect built-in candidates.
    final ImmutableCollection<BuiltIn> builtInCandidates =
        BuiltIn.BY_METHOD_NAME.get(name);
    final boolean hasUserFn = methodNames.contains(name) && e.has(name);

    if (builtInCandidates.isEmpty() && !hasUserFn) {
      // No postfix-eligible function found; fall back to field projection.
      return deduceFieldProjectionApp(e, postfixApp, v);
    }

    // Elaborate the receiver.
    final Variable vReceiver = unifier.variable();
    final Ast.Exp receiver2 = deduceExpType(e, postfixApp.receiver, vReceiver);

    // Pick a candidate and determine the calling form.
    final Ast.Exp fnExp;
    final boolean isTuple;
    int paramCount = -1;
    if (!builtInCandidates.isEmpty()) {
      final BuiltIn builtIn =
          pickBuiltInCandidate(
              e,
              postfixApp.receiver,
              vReceiver,
              postfixApp.arg,
              builtInCandidates);
      fnExp = postfixBuiltInFnExp(pos, builtIn);
      isTuple = isPostfixBuiltInTuple(builtIn);
      paramCount = postfixBuiltInParamCount(builtIn);
    } else {
      fnExp = ast.id(pos, name);
      isTuple = methodTupleNames.contains(name);
    }

    // Desugar the postfix call to a regular application.
    if (isTuple) {
      // x.f y → f (x, y)  or  x.f (a, b) → f (x, a, b)
      //
      // A unit argument is an argument here, rather than the absence of one:
      // a function whose parameter is a tuple has a place to put it, and
      // nothing else would reach that place. So `p.execute ()` runs a plan
      // that takes unit, where `c.close ()` merely closes a connection.
      final List<Ast.Exp> elems = new ArrayList<>();
      elems.add(receiver2);
      if (postfixApp.arg instanceof Ast.Tuple
          && spliceTuple(paramCount, (Ast.Tuple) postfixApp.arg)) {
        elems.addAll(((Ast.Tuple) postfixApp.arg).args);
      } else {
        elems.add(postfixApp.arg);
      }
      final Ast.Tuple spliced = ast.tuple(pos, elems);
      return deduceExpType(e, ast.apply(fnExp, spliced), v);
    } else if (postfixApp.arg.op == Op.UNIT_LITERAL) {
      // x.f () → f x  (no extra argument)
      return deduceExpType(e, ast.apply(fnExp, receiver2), v);
    } else {
      // x.f y → f x y  (curried with one extra argument)
      return deduceExpType(
          e, ast.apply(ast.apply(fnExp, receiver2), postfixApp.arg), v);
    }
  }

  /**
   * Desugars a {@link Ast.PostfixApp} as a field projection plus application:
   * {@code x.f arg} &rarr; {@code (#f x) arg}, {@code x.f ()} &rarr; {@code (#f
   * x) ()}.
   */
  private Ast.Exp deduceFieldProjectionApp(
      TypeEnv e, Ast.PostfixApp postfixApp, Variable v) {
    final Pos pos = postfixApp.pos();
    final Ast.Exp selector = ast.recordSelector(pos, postfixApp.methodName);
    final Ast.Exp projected = ast.apply(selector, postfixApp.receiver);
    return deduceExpType(e, ast.apply(projected, postfixApp.arg), v);
  }

  /**
   * Returns an expression that refers to a built-in function eligible for
   * postfix dispatch.
   */
  private static Ast.Exp postfixBuiltInFnExp(Pos pos, BuiltIn builtIn) {
    if (!builtIn.aliases().isEmpty()) {
      return ast.id(pos, builtIn.aliases().get(0));
    } else if (!builtIn.structure.equals("Top")
        && !builtIn.structure.equals("$")) {
      return ast.apply(
          ast.recordSelector(pos, builtIn.mlName),
          ast.id(pos, builtIn.structure));
    } else {
      return ast.id(pos, builtIn.mlName);
    }
  }

  /**
   * Returns true if the built-in function takes its first argument as part of a
   * tuple (tuple-splicing form), false if it takes it as a curried argument.
   */
  private boolean isPostfixBuiltInTuple(BuiltIn builtIn) {
    Type type = builtIn.typeFunction.apply(typeSystem);
    if (type instanceof ForallType) {
      type = ((ForallType) type).type;
    }
    return type instanceof FnType
        && ((FnType) type).paramType instanceof TupleType;
  }

  /**
   * Returns whether a tuple argument of a postfix call is spliced into the
   * call, or passed as one argument.
   *
   * <p>{@code x.f (a, b)} could be either, and the number of parameters says
   * which: a function of three takes the receiver and both, as {@code
   * String.substring} does; a function of two takes the receiver and the tuple,
   * which is the only way to pass a tuple to a function such as {@code
   * Spark.execute}. Where the count is not known -- a user's own method -- the
   * argument is spliced, as it always was.
   */
  private static boolean spliceTuple(int paramCount, Ast.Tuple arg) {
    return paramCount < 0 || paramCount == arg.args.size() + 1;
  }

  /**
   * Returns how many parameters a postfix built-in takes, counting the
   * receiver, or -1 if its parameter is not a tuple.
   */
  private int postfixBuiltInParamCount(BuiltIn builtIn) {
    Type type = builtIn.typeFunction.apply(typeSystem);
    if (type instanceof ForallType) {
      type = ((ForallType) type).type;
    }
    if (type instanceof FnType
        && ((FnType) type).paramType instanceof TupleType) {
      return ((TupleType) ((FnType) type).paramType).argTypes.size();
    }
    return -1;
  }

  /**
   * Picks the best built-in candidate for a postfix call by matching the
   * receiver's type constructor.
   *
   * <p>When multiple built-ins share an {@code mlName} (e.g. {@code
   * List.length}, {@code Bag.length}, {@code Vector.length}), we use three
   * strategies to determine the receiver's type constructor:
   *
   * <ol>
   *   <li>Scan recently-added type constraints ({@link #termOperatorOf}) — fast
   *       for literals and bound variables.
   *   <li>Solve the constraints ({@link #solvedTermOperatorOf}) — exact, and
   *       the only strategy that sees through a decomposition, as a query
   *       variable requires.
   *   <li>Inspect the receiver AST ({@link #receiverTypeHint}) — handles a
   *       receiver the solve leaves polymorphic.
   *   <li>Inspect the argument type ({@link #argTypeHint}) — handles chains
   *       through polymorphic functions such as {@code getOpt}, where the
   *       receiver type equals the argument type (e.g. {@code compare}, {@code
   *       max}, {@code min}, {@code rem}).
   * </ol>
   *
   * <p>The exact strategies come first because the AST hints are only guesses:
   * {@link #receiverTypeHint} looks a receiver's name up in the environment,
   * which is the wrong type when a query variable shadows it, as {@code xs}
   * does in {@code postfix.smli}.
   *
   * <p>If only one candidate exists, or we cannot determine the receiver's type
   * operator, we return the first candidate (which may still fail type-checking
   * if the type is wrong).
   */
  private BuiltIn pickBuiltInCandidate(
      TypeEnv e,
      Ast.Exp receiver,
      Variable vReceiver,
      Ast.Exp arg,
      ImmutableCollection<BuiltIn> candidates) {
    if (candidates.size() == 1) {
      return candidates.iterator().next();
    }
    String op = termOperatorOf(vReceiver);
    if (op == null) {
      op = solvedTermOperatorOf(vReceiver);
    }
    if (op == null) {
      op = receiverTypeHint(e, receiver);
    }
    if (op == null) {
      op = argTypeHint(e, arg, candidates);
    }
    if (op != null) {
      for (BuiltIn b : candidates) {
        if (receiverTypeOpIs(b, op)) {
          return b;
        }
      }
    }
    return candidates.iterator().next();
  }

  /**
   * Returns the type-term operator of the argument, used as a fallback
   * disambiguation strategy when the receiver's type is not directly
   * determinable.
   *
   * <p>Applies only to tuple-splicing built-ins where receiver type equals
   * argument type (e.g. {@code compare : T * T → order}, {@code max : T * T →
   * T}). For such functions, the argument's static type identifies the right
   * candidate.
   *
   * <p>Only uses the result if exactly one candidate matches, to avoid false
   * disambiguation.
   */
  private @Nullable String argTypeHint(
      TypeEnv e, Ast.Exp arg, ImmutableCollection<BuiltIn> candidates) {
    final Type argType = getType(e, arg);
    if (argType == null) {
      return null;
    }
    final String op = headTypeTermOp(argType);
    if (op == null) {
      return null;
    }
    // Accept only when exactly one candidate has this receiver type,
    // to avoid false disambiguation.
    long matches =
        candidates.stream().filter(b -> receiverTypeOpIs(b, op)).count();
    return matches == 1 ? op : null;
  }

  /**
   * Infers the type-term operator for a receiver expression by inspecting its
   * AST structure, before full type elaboration.
   *
   * <p>Supplements {@link #termOperatorOf} for cases such as {@code Apply}
   * nodes (e.g. {@code bag [1,2]}) where the type variable is only indirectly
   * constrained.
   */
  private @Nullable String receiverTypeHint(TypeEnv e, Ast.Exp receiver) {
    switch (receiver.op) {
      case LIST:
        return LIST_TY_CON;
      case ID:
        {
          final Type type = e.getTypeOpt(((Ast.Id) receiver).name);
          return type != null ? headTypeTermOp(type) : null;
        }
      case APPLY:
        return applyReceiverTypeHint(e, (Ast.Apply) receiver);
      case POSTFIX_APP:
        return postfixReceiverTypeHint(e, (Ast.PostfixApp) receiver);
      default:
        return null;
    }
  }

  /**
   * Returns the type-term operator for the result of a {@link Ast.PostfixApp}
   * receiver, examined before full elaboration.
   *
   * <p>For example, {@code xs.drop(1)} (a PostfixApp whose method is "drop" and
   * whose receiver is {@code xs : int list}) has result type {@code int list},
   * so this returns "list". This allows the outer call in {@code
   * xs.drop(1).drop 1} to disambiguate its candidate (List.drop vs Bag.drop vs
   * Vector.drop).
   */
  private @Nullable String postfixReceiverTypeHint(
      TypeEnv e, Ast.PostfixApp postfixApp) {
    final String name = postfixApp.methodName;
    final ImmutableCollection<BuiltIn> candidates =
        BuiltIn.BY_METHOD_NAME.get(name);
    if (candidates.isEmpty()) {
      return null;
    }
    final String innerHint = receiverTypeHint(e, postfixApp.receiver);
    if (innerHint == null && candidates.size() > 1) {
      return null;
    }
    final BuiltIn best;
    if (candidates.size() == 1) {
      best = candidates.iterator().next();
    } else {
      final String hint = requireNonNull(innerHint);
      best =
          candidates.stream()
              .filter(b -> receiverTypeOpIs(b, hint))
              .findFirst()
              .orElse(null);
      if (best == null) {
        return null;
      }
    }
    return fnResultTypeTermOp(best.typeFunction.apply(typeSystem));
  }

  /**
   * Returns the type-term operator for the result of an {@link Ast.Apply}
   * receiver expression, examining its structure before full elaboration.
   *
   * <p>Handles three shapes:
   *
   * <ol>
   *   <li>{@code Id(f) arg} — result type of function {@code f} in e.
   *   <li>{@code RecordSelector(field) Id(r)} — type of field {@code field} in
   *       the record type of {@code r}.
   *   <li>{@code Apply(RecordSelector(name), Id(r)) arg} — result type of
   *       method or qualified function {@code name} applied to receiver {@code
   *       r}; used when {@code r.name arg} was parsed as a field-projection
   *       chain due to the {@code eIsId} guard in the parser. Handles both
   *       method-style calls (looked up via {@link BuiltIn#BY_METHOD_NAME}) and
   *       qualified calls like {@code Time.fromSeconds} (looked up via {@link
   *       BuiltIn#BY_STRUCTURE}).
   * </ol>
   */
  private @Nullable String applyReceiverTypeHint(TypeEnv e, Ast.Apply apply) {
    if (apply.fn instanceof Ast.Id) {
      // e.g. bag [1, 2] → result type of bag()
      final Type fnType = e.getTypeOpt(((Ast.Id) apply.fn).name);
      return fnType != null ? fnResultTypeTermOp(fnType) : null;
    }
    if (apply.fn instanceof Ast.RecordSelector && apply.arg instanceof Ast.Id) {
      // e.g. Apply(#i, r) where r : {i:int, ...} → "int"
      final String fieldName = ((Ast.RecordSelector) apply.fn).name;
      final Type argType = e.getTypeOpt(((Ast.Id) apply.arg).name);
      if (argType instanceof RecordType) {
        final Type fieldType =
            ((RecordType) argType).argNameTypes.get(fieldName);
        if (fieldType != null) {
          return headTypeTermOp(fieldType);
        }
      }
      return null;
    }
    if (apply.fn instanceof Ast.Apply) {
      // e.g. Apply(Apply(RecordSelector("drop"), Id("xs")), 2)
      // — the result of xs.drop 2 intercepted as a postfix call.
      // Return the result type of method "drop" on xs.
      final Ast.Apply innerApply = (Ast.Apply) apply.fn;
      if (innerApply.fn instanceof Ast.RecordSelector
          && innerApply.arg instanceof Ast.Id) {
        final String name = ((Ast.RecordSelector) innerApply.fn).name;
        final ImmutableCollection<BuiltIn> candidates =
            BuiltIn.BY_METHOD_NAME.get(name);
        if (!candidates.isEmpty()) {
          final String innerHint = receiverTypeHint(e, innerApply.arg);
          if (innerHint == null && candidates.size() > 1) {
            return null;
          }
          final BuiltIn best;
          if (candidates.size() == 1) {
            best = candidates.iterator().next();
          } else {
            final String hint = requireNonNull(innerHint);
            best =
                candidates.stream()
                    .filter(b -> receiverTypeOpIs(b, hint))
                    .findFirst()
                    .orElse(null);
            if (best == null) {
              return null;
            }
          }
          return fnResultTypeTermOp(best.typeFunction.apply(typeSystem));
        }
        // Not a method: look up by structure name (e.g. "Time.fromSeconds").
        final String structureName = ((Ast.Id) innerApply.arg).name;
        final BuiltIn.Structure structure =
            BuiltIn.BY_STRUCTURE.get(structureName);
        if (structure != null) {
          final BuiltIn builtIn = structure.memberMap.get(name);
          if (builtIn != null) {
            return fnResultTypeTermOp(builtIn.typeFunction.apply(typeSystem));
          }
        }
      }
    }
    return null;
  }

  /**
   * Returns the top-level type-term operator for the given type, unwrapping
   * {@link ForallType} if needed.
   */
  private @Nullable String headTypeTermOp(Type type) {
    if (type instanceof ForallType) {
      type = ((ForallType) type).type;
    }
    final String op = typeTermOp(type);
    return op.isEmpty() ? null : op;
  }

  /**
   * Returns the result type's operator for a function type, unwrapping {@link
   * ForallType} if needed.
   */
  private @Nullable String fnResultTypeTermOp(Type type) {
    if (type instanceof ForallType) {
      type = ((ForallType) type).type;
    }
    if (type instanceof FnType) {
      return headTypeTermOp(((FnType) type).resultType);
    }
    return null;
  }

  /**
   * Whether a method's receiver type is {@code op}. A built-in whose parameter
   * is a collection, such as {@code Relational.count}, takes a list receiver
   * and a bag receiver alike.
   */
  private boolean receiverTypeOpIs(BuiltIn b, String op) {
    final String paramOp = firstParamReceiverTypeOp(b);
    if (paramOp.equals(COLLECTION_TY_CON)) {
      return op.equals(LIST_TY_CON) || op.equals(BAG_TY_CON);
    }
    return paramOp.equals(op);
  }

  /**
   * Returns the type-term operator of the receiver type for a method.
   *
   * <p>For example, {@code List.length} has first-param type {@code list('a)},
   * so this returns "list"; {@code Bag.length} returns "bag"; {@code Int.abs}
   * returns "int". For tuple-splicing forms (e.g. {@code List.drop}), the first
   * element of the tuple is the receiver.
   */
  private String firstParamReceiverTypeOp(BuiltIn b) {
    Type type = b.typeFunction.apply(typeSystem);
    if (type instanceof ForallType) {
      type = ((ForallType) type).type;
    }
    if (!(type instanceof FnType)) {
      return "";
    }
    return typeTermOp(((FnType) type).paramType);
  }

  /**
   * Returns the type-term operator for the given type, extracting the first
   * element for tuple types (used to identify the receiver type in
   * tuple-splicing form).
   */
  private String typeTermOp(Type type) {
    if (type instanceof ListType) {
      return LIST_TY_CON;
    }
    if (type instanceof DataType) {
      return ((DataType) type).name;
    }
    if (type instanceof PrimitiveType) {
      return ((PrimitiveType) type).moniker;
    }
    if (type instanceof TupleType) {
      // Tuple-splicing form: receiver is the first element of the tuple.
      final List<Type> argTypes = ((TupleType) type).argTypes;
      if (!argTypes.isEmpty()) {
        return typeTermOp(argTypes.get(0));
      }
    }
    return "";
  }

  /**
   * Scans the accumulated type constraints to find the type-term operator most
   * recently assigned to a variable.
   *
   * <p>After elaborating a receiver expression {@code e} with variable {@code
   * v}, the constraint {@code v = list(T)} (or "bag", "vector", etc.) will have
   * been added to {@link #terms}. This method scans backwards to find the
   * operator, following {@link Variable}-to-{@link Variable} links (which arise
   * when the receiver is a bound identifier whose type was inferred earlier).
   *
   * @return the operator string (e.g. "list", "bag", "vector"), or null if the
   *     variable is not yet constrained to a concrete type constructor
   */
  private @Nullable String termOperatorOf(Variable v) {
    return termOperatorOf(v, new HashSet<>());
  }

  /**
   * Returns the type-term operator of a variable according to a solve of the
   * constraints accumulated so far, or null if they have no solution or leave
   * the variable without a type constructor.
   *
   * <p>Answers where {@link #termOperatorOf} cannot. That method scans the
   * constraints for a term named alongside the variable, and a query variable
   * is never named alongside its type: {@code from i in [1, 2, 3]} constrains
   * the source to {@code collection(int, ordered)} and to {@code collection(v,
   * ord)}, and only decomposing the two puts {@code v} and {@code int}
   * together. Unification decomposes; a scan does not. So without this, {@code
   * from i in [1, 2, 3] yield i.toString ()} reaches the fallback and picks
   * whichever {@code toString} happens to come first.
   *
   * <p>Solving is affordable here because it is side-effect free (actions
   * affect only the local solve) and because consecutive receivers, having
   * added no constraints between them, share one solve.
   */
  private @Nullable String solvedTermOperatorOf(Variable v) {
    if (receiverSubstitutionAt != terms.size()) {
      receiverSubstitutionAt = terms.size();
      receiverSubstitution = solve();
    }
    return receiverSubstitution == null
        ? null
        : resolvedTermOperator(receiverSubstitution.resolve(v));
  }

  /**
   * Returns the type-term operator of a term that a substitution has resolved,
   * or null if it is a variable or one of the structural operators — function,
   * tuple, record — which are not type constructors.
   */
  private static @Nullable String resolvedTermOperator(Term t) {
    if (!(t instanceof Sequence)) {
      return null;
    }
    final Sequence seq = (Sequence) t;
    final String op = seq.operator;
    if (op.equals(COLLECTION_TY_CON)) {
      // Resolve a collection term to "list" or "bag" by its orderedness, as
      // termOperatorOf does, so that dispatch tells the two apart.
      final Term ord = seq.terms.get(1);
      if (ord instanceof Sequence) {
        switch (((Sequence) ord).operator) {
          case ORDERED:
            return LIST_TY_CON;
          case UNORDERED:
            return BAG_TY_CON;
          default:
            break;
        }
      }
      return null;
    }
    if (op.equals(FN_TY_CON)
        || op.equals(TUPLE_TY_CON)
        || op.startsWith(RECORD_TY_CON)) {
      return null;
    }
    return op;
  }

  private @Nullable String termOperatorOf(Variable v, Set<Variable> visited) {
    if (!visited.add(v)) {
      return null; // cycle guard
    }
    for (int i = terms.size() - 1; i >= 0; i--) {
      final TermVariable tv = terms.get(i);
      if (tv.variable.equals(v)) {
        if (tv.term instanceof Sequence) {
          final Sequence seq = (Sequence) tv.term;
          final String op = seq.operator;
          if (op.equals(COLLECTION_TY_CON)) {
            // Resolve a collection term to "list" or "bag" by its orderedness,
            // so overload and method resolution can distinguish the two.
            final String collOp = collectionTermOp(seq, visited);
            if (collOp != null) {
              return collOp;
            }
          } else if (!op.equals(FN_TY_CON)
              && !op.equals(TUPLE_TY_CON)
              && !op.startsWith(RECORD_TY_CON)) {
            // Skip structural operators that are not type constructors.
            return op;
          }
        } else if (tv.term instanceof Variable) {
          // Follow variable-to-variable links (e.g. bound identifier).
          final String op = termOperatorOf((Variable) tv.term, visited);
          if (op != null) {
            return op;
          }
        }
      }
    }
    return null;
  }

  /**
   * If {@code seq} is a collection term, returns {@link #LIST_TY_CON} or {@link
   * #BAG_TY_CON} according to its orderedness, or null if the orderedness is
   * not yet determined.
   */
  private @Nullable String collectionTermOp(
      Sequence seq, Set<Variable> visited) {
    Term ord = seq.terms.get(1);
    // Follow variable links to a concrete orderedness atom, if any.
    while (ord instanceof Variable && visited.add((Variable) ord)) {
      Term next = null;
      for (int i = terms.size() - 1; i >= 0; i--) {
        final TermVariable tv = terms.get(i);
        if (tv.variable.equals(ord)) {
          next = tv.term;
          break;
        }
      }
      if (next == null) {
        break;
      }
      ord = next;
    }
    if (ord instanceof Sequence) {
      final String op = ((Sequence) ord).operator;
      if (op.equals(ORDERED)) {
        return LIST_TY_CON;
      }
      if (op.equals(UNORDERED)) {
        return BAG_TY_CON;
      }
    }
    return null;
  }

  /**
   * Deduces the datatype of a function being applied to an argument. If the
   * function is overloaded, the argument will help us resolve the overloading.
   *
   * @param e Compile-time environment
   * @param fn Function expression (often an identifier)
   * @param vFn Variable for the function type
   * @param vArg Variable for the argument type
   * @param vResult Variable for the result type
   * @return the function expression with its type deduced
   */
  private Ast.Exp deduceApplyFnType(
      TypeEnv e, Ast.Exp fn, Variable vFn, Variable vArg, Variable vResult) {
    Type type = getType(e, fn);
    if (type instanceof MultiType) {
      final MultiType multiType = (MultiType) type;
      final PairList<Term, Term> argResults = PairList.of();
      for (Type type1 : multiType.types) {
        Subst subst = Subst.EMPTY;
        if (type1 instanceof ForallType) {
          for (int i = 0; i < ((ForallType) type1).parameterCount; i++) {
            subst = subst.plus(typeSystem.typeVariable(i), unifier.variable());
          }
          type1 = typeSystem.unqualified(type1);
        }
        FnType fnType = (FnType) type1;
        argResults.add(
            toTerm(fnType.paramType, subst), toTerm(fnType.resultType, subst));
      }
      // A user-declared overload ('over'/'inst') that reaches here as a
      // MultiType (e.g. a top-level overloaded name used in a later
      // declaration) can still yield a qualified type, so pass its name. A
      // built-in overloaded operator (e.g. '+') is not 'hasOverloaded', so its
      // name stays null and it continues to resolve or default as before.
      constrain(overloadName(e, fn), vArg, vResult, argResults);
      return reg(fn, vFn);
    }

    if (!(fn instanceof Ast.Id)) {
      return deduceExpType(e, fn, vFn);
    }
    final Ast.Id id = (Ast.Id) fn;
    if (!e.hasOverloaded(id.name)) {
      appliedIds.add(id);
      return deduceExpType(e, fn, vFn);
    }
    // "apply" is "f arg" and has type "v";
    // "f" is an overloaded name, and has type "vArg -> v";
    // "arg" has type "vArg".
    // To resolve overloading, we gather all known overloads, and apply
    // them as constraints to "vArg".
    final List<Variable> variables = new ArrayList<>();
    e.collectInstances(
        typeSystem,
        id.name,
        term -> {
          final Variable variable = toVariable(term);
          variables.add(variable);
          if (term instanceof Sequence) {
            Sequence sequence = (Sequence) term;
            if (sequence.operator.equals(FN_TY_CON)) {
              assert sequence.terms.size() == 2;
              Term arg = sequence.terms.get(0);
              Term result = sequence.terms.get(1);
              overloads.add(
                  new Inst(
                      id.name, variable, toVariable(arg), toVariable(result)));
            }
          }
        });
    final PairList<Term, Term> argResults = PairList.of();
    for (Inst inst : overloads) {
      if (inst.name.equals(id.name) && variables.contains(inst.vFn)) {
        argResults.add(inst.vArg, inst.vResult);
      }
    }
    constrain(id.name, vArg, vResult, argResults);
    return reg(id, vFn);
  }

  /**
   * Deduces the datatype of an aggregate function being applied to an argument.
   * If the function is overloaded, the argument will help us resolve the
   * overloading.
   *
   * @param e Compile-time environment
   * @param fn Function expression (often an identifier)
   * @param vFn Variable for the function type
   * @param vArg Variable for the argument type
   * @param vResult Variable for the result type
   * @return the function expression with its type deduced
   */
  private Ast.Exp deduceAggFnType(
      TypeEnv e,
      Ast.Exp fn,
      Variable vFn,
      Variable vArg,
      Variable vResult,
      AtomicBoolean overloaded) {
    Type type = getType(e, fn);
    if (type instanceof MultiType) {
      final MultiType multiType = (MultiType) type;
      final PairList<Term, Term> argResults = PairList.of();
      for (Type type1 : multiType.types) {
        Subst subst = Subst.EMPTY;
        if (type1 instanceof ForallType) {
          for (int i = 0; i < ((ForallType) type1).parameterCount; i++) {
            subst = subst.plus(typeSystem.typeVariable(i), unifier.variable());
          }
          type1 = typeSystem.unqualified(type1);
        }
        FnType fnType = (FnType) type1;
        argResults.add(
            toTerm(fnType.paramType, subst), toTerm(fnType.resultType, subst));
      }
      constrain(overloadName(e, fn), vArg, vResult, argResults);
      overloaded.set(true);
      return reg(fn, vFn);
    }

    if (!(fn instanceof Ast.Id) || !e.hasOverloaded(((Ast.Id) fn).name)) {
      overloaded.set(false);
      return deduceExpType(e, fn, vFn);
    }

    // "apply" is "f arg" and has type "v";
    // "f" is an overloaded name, and has type "vArg -> v";
    // "arg" has type "vArg".
    // To resolve overloading, we gather all known overloads, and apply
    // them as constraints to "vArg".
    overloaded.set(true);
    final Ast.Id id = (Ast.Id) fn;
    final List<Variable> variables = new ArrayList<>();
    e.collectInstances(
        typeSystem,
        id.name,
        term -> {
          final Variable variable = toVariable(term);
          variables.add(variable);
          if (term instanceof Sequence) {
            Sequence sequence = (Sequence) term;
            if (sequence.operator.equals(FN_TY_CON)) {
              assert sequence.terms.size() == 2;
              Term arg = sequence.terms.get(0);
              Term result = sequence.terms.get(1);
              overloads.add(
                  new Inst(
                      id.name, variable, toVariable(arg), toVariable(result)));
            }
          }
        });
    final PairList<Term, Term> argResults = PairList.of();
    for (Inst inst : overloads) {
      if (inst.name.equals(id.name) && variables.contains(inst.vFn)) {
        argResults.add(inst.vArg, inst.vResult);
      }
    }
    constrain(id.name, vArg, vResult, argResults);
    return reg(id, vFn);
  }

  private @Nullable Type getType(TypeEnv e, Ast.Exp exp) {
    switch (exp.op) {
      case BOOL_LITERAL:
        return PrimitiveType.BOOL;
      case CHAR_LITERAL:
        return PrimitiveType.CHAR;
      case INT_LITERAL:
        return PrimitiveType.INT;
      case REAL_LITERAL:
        return PrimitiveType.REAL;
      case STRING_LITERAL:
        return PrimitiveType.STRING;
      case UNIT_LITERAL:
        return PrimitiveType.UNIT;
      case WORD_LITERAL:
        return PrimitiveType.WORD;
      case ID:
        final Ast.Id id = (Ast.Id) exp;
        Type type = e.getTypeOpt(id.name);
        if (type != null) {
          reg(exp, toTerm(type, Subst.EMPTY));
        }
        return type;
      case APPLY:
        final Ast.Apply apply = (Ast.Apply) exp;
        if (apply.fn.op == Op.RECORD_SELECTOR) {
          Type argType = getType(e, apply.arg);
          if (argType instanceof RecordType) {
            final Ast.RecordSelector recordSelector =
                (Ast.RecordSelector) apply.fn;
            return ((RecordType) argType).argNameTypes.get(recordSelector.name);
          }
        }
        // fall through
      default:
        return null;
    }
  }

  private Ast.RecordSelector deduceRecordSelectorType(
      Ast.RecordSelector recordSelector, Variable vArg, Variable vResult) {
    final String fieldName = recordSelector.name;
    if (recordSelector.safe) {
      // Safe navigation "e?.f": the receiver "e" is a record wrapped in one or
      // more functor layers (option, list). Tunnel through all the layers to
      // the record, project "f", and re-wrap the field type in the same layers.
      // The field's own type is preserved: if "e" has type "{f:int option}
      // option" then "e?.f" has type "int option option".
      actionMap.put(
          vArg,
          (v, t, substitution, termPairs) ->
              resolveSafeField(
                  ImmutableList.of(),
                  fieldName,
                  t,
                  vResult,
                  substitution,
                  termPairs));
    } else {
      // Plain "#f e": when we resolve "vArg" (the argument type) to a record
      // "{a: int, b: real}" and "f" is "b", we can declare "vResult" to be
      // "real".
      actionMap.put(
          vArg,
          (v, t, substitution, termPairs) -> {
            final Term fieldType = lookupField(t, fieldName, substitution);
            if (fieldType != null) {
              termPairs.accept(substitution.resolve(vResult), fieldType);
            }
          });
    }
    return recordSelector;
  }

  /**
   * Tunnels through the functor layers of a safe-navigation receiver to the
   * record, projects {@code fieldName}, and binds {@code vResult} to the field
   * type re-wrapped in those layers. {@code functors} is the stack of layers
   * peeled so far (outermost first). Defers if a layer is not yet resolved.
   */
  private void resolveSafeField(
      List<Sequence> functors,
      String fieldName,
      Term term,
      Variable vResult,
      Unifier.Substitution substitution,
      BiConsumer<Term, Term> termPairs) {
    final Term t = substitution.resolve(term);
    if (t instanceof Variable) {
      // A layer (or the record) is not yet resolved; defer until it is.
      // Other safe selectors on the same receiver, such as "w?.a" and
      // "w?.b", may be waiting for the same variable, so add to its
      // actions rather than replace them.
      addAction(
          (Variable) t,
          (v, t2, sub, tp) ->
              resolveSafeField(functors, fieldName, t2, vResult, sub, tp));
      return;
    }
    if (!(t instanceof Sequence)) {
      return; // not a record or functor; reported by the post-pass
    }
    final Sequence seq = (Sequence) t;
    if (isSafeNavFunctor(seq.operator) && !seq.terms.isEmpty()) {
      // Tunnel through this functor layer. The element is always the first
      // term; any further terms (e.g. a collection's orderedness) are retained
      // so the layer can be reconstructed exactly when re-wrapping.
      resolveSafeField(
          ImmutableList.<Sequence>builder().addAll(functors).add(seq).build(),
          fieldName,
          seq.terms.get(0),
          vResult,
          substitution,
          termPairs);
      return;
    }
    // Reached a non-functor type; it must be a record with field "f".
    final Term fieldType = lookupField(seq, fieldName, substitution);
    if (fieldType == null) {
      return; // not a record, or no such field; reported by the post-pass
    }
    // Re-wrap the field type in the functor layers (innermost layer first),
    // preserving each layer's non-element terms (e.g. orderedness).
    Term result = fieldType;
    for (int i = functors.size() - 1; i >= 0; i--) {
      final Sequence layer = functors.get(i);
      final List<Term> args = new ArrayList<>(layer.terms);
      args.set(0, result);
      result = unifier.apply(layer.operator, args);
    }
    termPairs.accept(substitution.resolve(vResult), result);
  }

  /**
   * Registers an action to be called when a variable is resolved; if the
   * variable already has an action, both are called, the earlier first.
   */
  private void addAction(Variable variable, Action action) {
    actionMap.merge(
        variable,
        action,
        (a0, a1) ->
            (v, t, substitution, termPairs) -> {
              a0.accept(v, t, substitution, termPairs);
              a1.accept(v, t, substitution, termPairs);
            });
  }

  /**
   * Whether {@code op} is a functor type-constructor through which safe
   * navigation {@code ?.} projects fields.
   */
  private static boolean isSafeNavFunctor(String op) {
    // Accepts both term operators (a collection term is "$collection") and
    // type-constructor names (a bag/list type is "bag"/"list").
    return op.equals("option")
        || op.equals("vector")
        || op.equals(LIST_TY_CON)
        || op.equals(BAG_TY_CON)
        || op.equals(COLLECTION_TY_CON);
  }

  /**
   * Looks up field {@code fieldName} in record term {@code t}, returning the
   * resolved field-type term, or null if {@code t} is not a record or has no
   * such field.
   */
  private static @Nullable Term lookupField(
      Term t, String fieldName, Unifier.Substitution substitution) {
    t = unaliasTerm(t);
    if (t instanceof Sequence) {
      final Sequence sequence = (Sequence) t;
      final List<String> fieldList = fieldList(sequence);
      if (fieldList != null) {
        final int i = fieldList.indexOf(fieldName);
        if (i >= 0) {
          return substitution.resolve(sequence.terms.get(i));
        }
      }
    }
    return null;
  }

  /** Returns an accessor that finds a record field by name, not position. */
  private static UnaryOperator<Term> fieldAccessor(
      UnaryOperator<Term> accessor, String labelName, int i) {
    return term -> {
      final Sequence sequence = (Sequence) accessor.apply(term);
      final List<String> names = fieldList(sequence);
      final int index = names == null ? -1 : names.indexOf(labelName);
      return sequence.terms.get(index >= 0 ? index : i);
    };
  }

  /** Inverse of {@link #recordLabel(NavigableSet)}. */
  static @Nullable List<String> fieldList(final Sequence sequence) {
    if (sequence.operator.equals(RECORD_TY_CON)) {
      return ImmutableList.of();
    } else if (sequence.operator.startsWith(RECORD_TY_CON + ":")) {
      final List<String> fields = splitQuoted(sequence.operator, ':', '`');
      return skip(fields);
    } else if (sequence.operator.equals(TUPLE_TY_CON)) {
      final int size = sequence.terms.size();
      return TupleType.ordinalNames(size);
    } else {
      return null;
    }
  }

  /** Inverse of {@link #fieldList(Sequence)}. */
  static String recordLabel(NavigableSet<String> labels) {
    return RECORD_TY_CON + ":" + joinQuoted(labels, ':', '`');
  }

  private Ast.Match deduceMatchType(
      TypeEnv e,
      Ast.Match match,
      Variable argVariable,
      Variable resultVariable) {
    final Variable vPat = unifier.variable();
    final PairList<Ast.IdPat, Term> termMap1 = PairList.of();
    final Consumer<PatTerm> consumer = p -> termMap1.add(p.id, p.term);
    final Ast.Pat pat =
        deducePatType(e, match.pat, consumer, null, vPat, t -> t);
    TypeEnv e2 = bindAll(e, termMap1);
    Ast.Exp exp2 = deduceExpType(e2, match.exp, resultVariable);
    Ast.Match match2 = match.copy(pat, exp2);
    return reg(match2, argVariable, fnTerm(vPat, resultVariable));
  }

  private List<Ast.Match> deduceMatchListType(
      TypeEnv e,
      List<Ast.Match> matchList,
      NavigableSet<String> labelNames,
      Variable argVariable,
      Variable resultVariable) {
    for (Ast.Match match : matchList) {
      if (match.pat instanceof Ast.RecordPat) {
        labelNames.addAll(((Ast.RecordPat) match.pat).args.keySet());
      }
    }
    final List<Ast.Match> matchList2 = new ArrayList<>();
    for (Ast.Match match : matchList) {
      final PairList<Ast.IdPat, Term> termMap = PairList.of();
      final Consumer<PatTerm> consumer = p -> termMap.add(p.id, p.term);
      final Ast.Pat pat2 =
          deducePatType(
              e, match.pat, consumer, labelNames, argVariable, t -> t);
      final TypeEnv e2 = bindAll(e, termMap);
      final Ast.Exp exp2 = deduceExpType(e2, match.exp, resultVariable);
      matchList2.add(match.copy(pat2, exp2));
    }
    return matchList2;
  }

  private Ast.If deduceIfType(TypeEnv e, Ast.If if_, Variable v) {
    final Variable v2 = unifier.variable();
    final Ast.Exp condition2 = deduceExpType(e, if_.condition, v2);
    equiv(v2, toTerm(PrimitiveType.BOOL));
    final Ast.Exp ifTrue2 = deduceExpType(e, if_.ifTrue, v);
    final Ast.Exp ifFalse2 = deduceExpType(e, if_.ifFalse, v);
    return reg(if_.copy(condition2, ifTrue2, ifFalse2), v);
  }

  private Ast.Raise deduceRaiseType(TypeEnv e, Ast.Raise raise, Variable v) {
    // 'raise' takes an expression of type 'exn' and returns a value of any
    // type, since it never returns.
    final Variable vExn = unifier.variable();
    equiv(vExn, toTerm(typeSystem.lookup("exn"), Subst.EMPTY));
    final Ast.Exp exp2 = deduceExpType(e, raise.exp, vExn);
    return reg(raise.copy(exp2), v);
  }

  private Ast.Case deduceCaseType(TypeEnv e, Ast.Case case_, Variable v) {
    final Variable v2 = unifier.variable();
    final Ast.Exp e2b = deduceExpType(e, case_.exp, v2);
    final NavigableSet<String> labelNames = new TreeSet<>();
    final Term argTerm = map.get(e2b);
    final Term argType = argTerm == null ? null : unaliasTerm(argTerm);
    if (argType instanceof Sequence) {
      final List<String> fieldList = fieldList((Sequence) argType);
      if (fieldList != null) {
        labelNames.addAll(fieldList);
      }
    }
    final List<Ast.Match> matchList2 =
        deduceMatchListType(e, case_.matchList, labelNames, v2, v);
    return reg(case_.copy(e2b, matchList2), v);
  }

  private Ast.Aggregate deduceAggregateType(
      AggFrame aggFrame, Ast.Aggregate aggregate, Variable v) {
    final Triple p = aggFrame.p;
    requireNonNull(p.c);

    // The collection that is the input to the aggregate function is
    // ordered iff the input is ordered.
    final Variable vArg = unifier.variable();
    final Variable cArg = unifier.variable();
    final Ast.Exp arg2;
    try {
      ++aggFrame.activeCount;
      arg2 = deduceExpType(p.e, aggregate.argument, vArg);
    } finally {
      --aggFrame.activeCount;
    }

    final Variable vAgg = unifier.variable();
    final Ast.Exp aggregateFn2 =
        deduceApplyFnType(p.e, aggregate.aggregate, vAgg, cArg, v);
    reg(aggregate.aggregate, vAgg);

    final Sequence fnType = fnTerm(cArg, v);
    equiv(vAgg, fnType);

    switch (aggKind(p.e, aggregate.aggregate)) {
      case COLLECTION:
      case USER_UNKNOWN:
        isCollectionOf(cArg, vArg);
        break;
      case BAG:
        // For non-overloaded bag-only aggregates (e.g., sum, count),
        // directly set the collection kind. This avoids a conflict when
        // the input ordering differs from the function's parameter type.
        equiv(cArg, bagTerm(vArg));
        break;
      case LIST:
        // Non-overloaded list-only aggregate.
        equiv(cArg, listTerm(vArg));
        break;
      default:
        // For overloaded, polymorphic, or non-Id aggregates,
        // link the collection type to the input ordering so the unifier
        // selects the correct variant or adapts to the input.
        sameOrderedness(cArg, vArg, p.c, p.v);
        break;
    }

    final Ast.Aggregate aggregate2 = aggregate.copy(aggregateFn2, arg2);
    return reg(aggregate2, v);
  }

  private AstNode deduceValBindType(
      TypeEnv e,
      Ast.ValBind valBind,
      PairList<Ast.IdPat, Term> termMap,
      Variable vPat) {
    tyVarScopes.push(new HashMap<>());
    try {
      final Consumer<PatTerm> consumer = p -> termMap.add(p.id, p.term);
      final Ast.Pat pat =
          deducePatType(e, valBind.pat, consumer, null, vPat, t -> t);
      final Ast.Exp exp = deduceExpType(e, valBind.exp, vPat);
      final Ast.ValBind valBind2 = valBind.copy(pat, exp);
      if (valBind2.pat instanceof Ast.IdPat) {
        if (e.hasOverloaded(((Ast.IdPat) valBind2.pat).name)) {
          // We are assigning to an overloaded name. Morel only allows overloads
          // for function values. So, create a function type so that we can
          // (after resolution) access the argument and result type. In
          //   over foo;
          //   val inst foo = fn NONE => [] | SOME x => [x]
          // "inst foo" has function type "'a option -> 'a list" (vPat),
          // argument "'a option" (v2), result "'a list" (v3).
          final Variable v2 = unifier.variable();
          final Variable v3 = unifier.variable();
          overloads.add(
              new Inst(((Ast.IdPat) valBind2.pat).name, vPat, v2, v3));
          Term term = fnTerm(v2, v3);
          equiv(vPat, term);
        }
      }
      map.put(valBind2, toTerm(PrimitiveType.UNIT));
      return valBind2;
    } finally {
      tyVarScopes.pop();
    }
  }

  private static TypeEnv bindAll(TypeEnv e, PairList<Ast.IdPat, Term> termMap) {
    for (Map.Entry<Ast.IdPat, Term> entry : termMap) {
      e = e.bind(entry.getKey().name, entry.getValue());
    }
    return e;
  }

  /**
   * Binds the declarations of a {@code let} into the environment, generalizing
   * value bindings so that they can be used polymorphically in the body
   * (Hindley-Milner let-polymorphism).
   *
   * <p>Generalization works at the term level: we solve the constraints so far,
   * find which of the binding's type variables are local (not reachable from
   * any variable that existed before the declaration), and bind a factory that,
   * on each use, copies the binding's (resolved) type term with fresh variables
   * for those local variables. Non-value bindings (the value restriction) and
   * overload instances are bound monomorphically, exactly as before.
   */
  private TypeEnv bindDeclGeneralized(
      TypeEnv e,
      PairList<Ast.IdPat, Term> termMap,
      List<Variable> priorVars,
      Ast.Decl decl) {
    final Set<String> valueNames = generalizableNames(decl);
    if (valueNames.isEmpty()) {
      return bindAll(e, termMap);
    }

    // Solve the constraints accumulated so far. Actions (e.g. flex-record
    // field resolution) affect only this local solve, so it is side-effect
    // free and we can run it as often as we like. A binding whose type is
    // determined by such an action -- a flex/progressive record whose fields
    // are supplied by how the binding is used -- is left un-generalized (see
    // overlapsAction), because our generalization creates fresh variables that
    // would not carry the action.
    final List<TermTerm> termPairs = new ArrayList<>();
    terms.forEach(tv -> termPairs.add(new TermTerm(tv.term, tv.variable)));
    final Result result =
        unifier.unify(termPairs, actionMap, constraints, Tracers.nullTracer());
    if (!(result instanceof Substitution)) {
      return bindAll(e, termMap);
    }
    final Substitution subst = (Substitution) result;

    // Compute the type variables that are free in the enclosing environment:
    // everything reachable by resolving a variable that existed before this
    // declaration. A binding variable is generalizable only if it is not one
    // of these.
    final Set<Variable> envVars = new HashSet<>();
    for (Variable v : priorVars) {
      collectVars(subst.resolve(v), envVars);
    }
    // As in Standard ML, a type variable of an overloaded built-in operator
    // (such as the 'num' of '-') is not generalized. Its type comes from how
    // the binding is used, or, failing that, from the operator's default.
    for (Map.Entry<Variable, PrimitiveType> entry : preferredTypes) {
      collectVars(subst.resolve(entry.getKey()), envVars);
    }

    // Variables that still carry an unresolved overload constraint. A binding
    // that mentions one is qualified; it is generalized (with dictionary
    // passing) by the separate qualified-type machinery, not here.
    final Set<Variable> constrainedVars = new HashSet<>();
    if (result instanceof SubstitutionResult) {
      for (Constraint c : ((SubstitutionResult) result).residualConstraints) {
        collectVars(subst.resolve(c.arg), constrainedVars);
        if (c.result != null) {
          collectVars(subst.resolve(c.result), constrainedVars);
        }
      }
    }

    TypeEnv e2 = e;
    for (Map.Entry<Ast.IdPat, Term> entry : termMap) {
      final String name = entry.getKey().name;
      final Term term = entry.getValue();
      if (!valueNames.contains(name)) {
        e2 = e2.bind(name, term);
        continue;
      }
      final Term resolved = subst.resolve(term);
      final Set<Variable> bindingVars = new LinkedHashSet<>();
      collectVars(resolved, bindingVars);
      if (overlapsAction(bindingVars, subst)) {
        // The binding's type is determined in part by a field-resolution action
        // (a flex/progressive record whose fields come from how it is used).
        // Generalizing creates fresh variables that would not carry that
        // action, so bind it monomorphically.
        e2 = e2.bind(name, term);
        continue;
      }
      final Set<Variable> genVars = new LinkedHashSet<>(bindingVars);
      genVars.removeAll(envVars);
      if (genVars.isEmpty()) {
        // Monomorphic.
        e2 = e2.bind(name, term);
      } else if (intersects(bindingVars, constrainedVars)) {
        // Qualified binding: generalize as a 'forall ... => ...' scheme so
        // that each use re-emits the overload constraints (and the resolver's
        // dictionary passing applies). This is only possible when there are no
        // free environment variables, because a scheme type cannot capture the
        // enclosing unifier variables.
        final Type scheme =
            intersects(bindingVars, envVars)
                ? null
                : qualifiedScheme(resolved, bindingVars, subst, result);
        if (scheme == null) {
          e2 = e2.bind(name, term);
        } else {
          e2 = e2.bind(name, Kind.VAL, ts -> toTerm(scheme, Subst.EMPTY));
        }
      } else {
        // Non-qualified: bind a factory that copies the resolved type term with
        // fresh variables for the generalizable variables on each use. (Unlike
        // a scheme, this keeps the free environment variables shared.)
        e2 =
            e2.bind(
                name,
                Kind.VAL,
                ts -> {
                  final Map<Variable, Term> fresh = new HashMap<>();
                  for (Variable g : genVars) {
                    fresh.put(g, unifier.variable());
                  }
                  return resolved.apply(fresh);
                });
      }
    }
    return e2;
  }

  /**
   * Builds a generalized qualified-type scheme ({@code forall ... {name : ...}
   * => ...}) for a value binding whose type term is {@code resolved} and which
   * carries unresolved overload constraints. Returns null if it has no such
   * constraints.
   */
  private @Nullable Type qualifiedScheme(
      Term resolved,
      Set<Variable> bindingVars,
      Substitution subst,
      Result result) {
    if (!(result instanceof SubstitutionResult)) {
      return null;
    }
    final TypeMap tempTypeMap =
        new TypeMap(
            typeSystem,
            map,
            subst,
            ImmutableMap.of(),
            displacedTypes,
            unnamedChecks);
    final List<QualifiedType.Predicate> predicates = new ArrayList<>();
    for (Constraint c : ((SubstitutionResult) result).residualConstraints) {
      if (c.name == null || c.result == null) {
        continue;
      }
      final Set<Variable> cVars = new HashSet<>();
      collectVars(subst.resolve(c.arg), cVars);
      if (!intersects(cVars, bindingVars)) {
        continue;
      }
      final Type argType = tempTypeMap.termToType(c.arg);
      final Type resultType = tempTypeMap.termToType(c.result);
      final Type predType = typeSystem.fnType(argType, resultType);
      final List<Type> candidates = new ArrayList<>();
      if (c.argResults != null) {
        c.argResults.forEach(
            (a, r) ->
                candidates.add(
                    typeSystem.fnType(
                        tempTypeMap.termToType(a), tempTypeMap.termToType(r))));
      }
      predicates.add(new QualifiedType.Predicate(c.name, predType, candidates));
    }
    if (predicates.isEmpty()) {
      return null;
    }
    final Type body = tempTypeMap.termToType(resolved);
    return typeSystem.ensureClosed(typeSystem.qualifiedType(predicates, body));
  }

  /**
   * Returns whether any of {@code bindingVars} is the target of a pending
   * field-resolution action (i.e. a flex/progressive record whose fields are
   * supplied later). A binding whose type depends on such an action cannot be
   * generalized by copying its term, because the copy's fresh variables would
   * not carry the action.
   */
  private boolean overlapsAction(
      Set<Variable> bindingVars, Substitution subst) {
    for (Variable actionVar : actionMap.keySet()) {
      final Set<Variable> actionVars = new HashSet<>();
      collectVars(subst.resolve(actionVar), actionVars);
      if (intersects(actionVars, bindingVars)) {
        return true;
      }
    }
    return false;
  }

  /** Collects the variables that occur in a term. */
  private static void collectVars(Term term, Set<Variable> vars) {
    if (term instanceof Variable) {
      vars.add((Variable) term);
    } else if (term instanceof Sequence) {
      for (Term t : ((Sequence) term).terms) {
        collectVars(t, vars);
      }
    }
  }

  /**
   * Returns the names bound by {@code decl} that may be generalized: names
   * bound (by an {@code IdPat}) to a syntactic value, in a non-instance value
   * declaration. The value restriction (only generalizing syntactic values)
   * keeps generalization sound. Recursive ({@code fun}) bindings may be
   * generalized: within the definition the name is monomorphic (recursion is
   * not polymorphic), but it is generalized for use in the body.
   */
  private static Set<String> generalizableNames(Ast.Decl decl) {
    final Set<String> names = new HashSet<>();
    if (decl instanceof Ast.ValDecl) {
      final Ast.ValDecl valDecl = (Ast.ValDecl) decl;
      if (valDecl.inst) {
        return names;
      }
      for (Ast.ValBind valBind : valDecl.valBinds) {
        if (valBind.pat instanceof Ast.IdPat
            && isValueExp(valBind.exp)
            && !containsQuery(valBind.exp)) {
          names.add(((Ast.IdPat) valBind.pat).name);
        }
      }
    }
    return names;
  }

  /**
   * Returns whether an expression contains a relational query ({@code from},
   * {@code exists}, {@code forall}). Such an expression compiles to a
   * stack-based plan that our term-copy generalization does not preserve, so
   * bindings that contain one are not generalized.
   */
  private static boolean containsQuery(Ast.Exp exp) {
    final boolean[] found = {false};
    exp.accept(
        new Visitor() {
          @Override
          protected void visit(Ast.From from) {
            found[0] = true;
            super.visit(from);
          }

          @Override
          protected void visit(Ast.Exists exists) {
            found[0] = true;
            super.visit(exists);
          }

          @Override
          protected void visit(Ast.Forall forall) {
            found[0] = true;
            super.visit(forall);
          }
        });
    return found[0];
  }

  /** Returns whether an expression is a syntactic value. */
  private static boolean isValueExp(Ast.Exp exp) {
    switch (exp.op) {
      case FN:
      case ID:
      case BOOL_LITERAL:
      case CHAR_LITERAL:
      case INT_LITERAL:
      case REAL_LITERAL:
      case STRING_LITERAL:
      case UNIT_LITERAL:
      case WORD_LITERAL:
        return true;
      default:
        return false;
    }
  }

  private Ast.Decl deduceDeclType(
      TypeEnv e, Ast.Decl node, PairList<Ast.IdPat, Term> termMap) {
    switch (node.op) {
      case OVER_DECL:
        final Ast.OverDecl overDecl = (Ast.OverDecl) node;
        return deduceOverDeclType(overDecl, termMap);

      case VAL_DECL:
        return deduceValDeclType(e, (Ast.ValDecl) node, termMap);

      case FUN_DECL:
        final Ast.ValDecl valDecl = toValDecl(e, (Ast.FunDecl) node);
        return deduceValDeclType(e, valDecl, termMap);

      case TYPE_DECL:
        final Ast.TypeDecl typeDecl = (Ast.TypeDecl) node;
        return deduceTypeDeclType(e, typeDecl, termMap);

      case DATATYPE_DECL:
        final Ast.DatatypeDecl datatypeDecl = (Ast.DatatypeDecl) node;
        return deduceDataTypeDeclType(datatypeDecl, termMap);

      case SIGNATURE_DECL:
        // Signatures are interface declarations that don't evaluate to anything
        // For now, we just parse them and return unit type
        map.put(node, toTerm(PrimitiveType.UNIT));
        return node;

      case ATTRIBUTED_DECL:
        // Attributes are inert: type-check the inner decl, discard the
        // wrapper. (Tooling that wants the attributes can use Sys.parseTree
        // on the original source.)
        return deduceDeclType(e, ((Ast.AttributedDecl) node).decl, termMap);

      case FLOATING_ATTR_DECL:
        // Floating attributes evaluate to unit; they carry no runtime
        // semantics yet.
        map.put(node, toTerm(PrimitiveType.UNIT));
        return node;

      default:
        throw new AssertionError(
            "cannot deduce type for " + node.op + " [" + node + "]");
    }
  }

  private Ast.Decl deduceTypeDeclType(
      TypeEnv e, Ast.TypeDecl typeDecl, PairList<Ast.IdPat, Term> termMap) {
    // The bindings in a 'type ... and ...' group are simultaneous, so every
    // name the group binds is displaced throughout it, not just in the body
    // of its own binding. Resolve them all before converting any body.
    final Map<String, Type.Key> displacedKeys = new LinkedHashMap<>();
    typeDecl.binds.forEach(
        bind -> {
          final Type.Key key = displacedKey(bind.name.name);
          if (key != null) {
            displacedKeys.put(bind.name.name, key);
          }
        });

    final List<Type.Key> keys = new ArrayList<>();
    final List<Ast.TypeBind> binds = new ArrayList<>();
    for (Ast.TypeBind bind : typeDecl.binds) {
      // Check that every type-constructor reference in the body has the right
      // number of arguments before we materialize the key.
      checkTypeConstructorArities(typeSystem, bind.type);
      // The body may not use a type variable that is not in the head.
      checkBoundTyVars(bind.tyVars, ImmutableList.of(bind.type));
      final KeyBuilder keyBuilder =
          new KeyBuilder(displacedKeys, this::declExpKey);
      bind.tyVars.forEach(keyBuilder::toTypeKey);
      final Ast.TypeBind bind0 = bind.copy(checkTypes(e, bind.type));
      final Type.Key bodyKey = keyBuilder.toTypeKey(bind0.type);

      // Resolve the conditions before the key is built, so that the type holds
      // the resolved nodes; Resolver converts them to Core by looking them up
      // in this TypeMap, and would not find the originals.
      final Ast.TypeBind bind2 = check(e, bind0, bodyKey.toType(typeSystem));
      binds.add(bind2);
      keys.add(
          Keys.alias(
              bind2.name.name,
              bodyKey,
              Keys.ordinals(bind2.tyVars.size()),
              bind2.checks));
    }
    final List<Type> types = typeSystem.typesFor(keys);

    final Ast.TypeDecl typeDecl2 = typeDecl.copy(binds);
    map.put(typeDecl2, toTerm(PrimitiveType.UNIT));
    return typeDecl2;
  }

  /**
   * Resolves the conditions of every checked type written inside a type,
   * returning the type with the resolved conditions in place.
   *
   * <p>A condition must be resolved before the key is built, so that the type
   * holds nodes this {@link TypeMap} knows; {@link Resolver} converts them to
   * Core by looking them up here.
   */
  private Ast.Type checkTypes(TypeEnv e, Ast.Type type) {
    switch (type.op) {
      case CHECKED_TYPE:
        final Ast.CheckedType checkedType = (Ast.CheckedType) type;
        final Ast.Type body = checkTypes(e, checkedType.type);
        return ast.checkedType(
            checkedType.pos(),
            body,
            deduceChecks(e, toType(body, typeSystem), checkedType.checks));

      case RECORD_TYPE:
        final Ast.RecordType recordType = (Ast.RecordType) type;
        final Map<String, Ast.Type> fieldTypes = new LinkedHashMap<>();
        recordType.fieldTypes.forEach(
            (name, t) -> fieldTypes.put(name, checkTypes(e, t)));
        return fieldTypes.equals(recordType.fieldTypes)
            ? type
            : ast.recordType(type.pos(), fieldTypes);

      case TUPLE_TYPE:
        if (!(type instanceof Ast.TupleType)) {
          // A composite type shares this op, and is reported elsewhere.
          return type;
        }
        final Ast.TupleType tupleType = (Ast.TupleType) type;
        final List<Ast.Type> types =
            transformEager(tupleType.types, t -> checkTypes(e, t));
        return types.equals(tupleType.types)
            ? type
            : ast.tupleType(type.pos(), types);

      case FUNCTION_TYPE:
        final Ast.FunctionType functionType = (Ast.FunctionType) type;
        final Ast.Type paramType = checkTypes(e, functionType.paramType);
        final Ast.Type resultType = checkTypes(e, functionType.resultType);
        return paramType.equals(functionType.paramType)
                && resultType.equals(functionType.resultType)
            ? type
            : ast.functionType(type.pos(), paramType, resultType);

      case NAMED_TYPE:
        final Ast.NamedType namedType = (Ast.NamedType) type;
        final List<Ast.Type> args =
            transformEager(namedType.types, t -> checkTypes(e, t));
        return args.equals(namedType.types)
            ? type
            : ast.namedType(type.pos(), args, namedType.name);

      default:
        return type;
    }
  }

  /**
   * Deduces the type of a {@code check} clause, which must be a function from
   * the type it constrains to {@code bool}.
   *
   * <p>The condition sees the type as the type it abbreviates. The value being
   * checked has not yet been admitted to the checked type, so the constraint
   * may not be assumed of it; without this, {@code type nat = int check i => i
   * >= 0} would be checking a value that it already claims is a {@code nat}.
   */
  private Ast.TypeBind check(TypeEnv e, Ast.TypeBind bind, Type baseType) {
    if (bind.checks.isEmpty()) {
      return bind;
    }
    if (!bind.tyVars.isEmpty()) {
      throw new CompileException(
          format("cannot check parameterized type '%s'", bind.name.name),
          false,
          bind.pos());
    }
    return bind.copy(deduceChecks(e, baseType, bind.checks));
  }

  /** Deduces the type of each condition of a checked type. */
  private List<Ast.Fn> deduceChecks(
      TypeEnv e, Type baseType, List<Ast.Fn> checks) {
    return deduceChecks(e, toTerm(baseType, Subst.EMPTY), checks);
  }

  /**
   * As {@link #deduceChecks(TypeEnv, Type, List)}, against a term rather than a
   * type.
   *
   * <p>An expression's condition is typed against the variable the expression
   * was deduced into, which is what lets the base type be unknown: it need
   * never be materialized, and it is not written anywhere.
   */
  private List<Ast.Fn> deduceChecks(
      TypeEnv e, Term baseTerm, List<Ast.Fn> checks) {
    final Term checkTerm =
        unifier.apply(FN_TY_CON, baseTerm, toTerm(PrimitiveType.BOOL));
    final List<Ast.Fn> checks2 = new ArrayList<>();
    for (Ast.Fn check : checks) {
      final Variable v = equiv(unifier.variable(), checkTerm);
      checks2.add((Ast.Fn) deduceExpType(e, check, v));
    }
    return checks2;
  }

  /**
   * Returns the key to use for a reference to {@code name} in the body of a
   * {@code type} declaration that binds {@code name}, or null if {@code name}
   * is not currently bound (in which case {@link #checkTypeConstructorArities}
   * has already reported it).
   */
  private Type.@Nullable Key displacedKey(String name) {
    final Type type = typeSystem.lookupOpt(name);
    if (type == null) {
      return null;
    }
    if (type instanceof AliasType) {
      // A type alias is transparent, so expand it. Standard ML displays
      // 'type t = int; type t = t list' as 'type t = int list'.
      return ((AliasType) type).type.key();
    }
    // A datatype is generative, so it cannot be expanded. Wrap it in an alias
    // that renders '?.d', as Standard ML does. The wrapper holds the
    // datatype's own key rather than its name, so that shadowing the same name
    // twice gives two distinct types, both displayed '?.d' -- again as in
    // Standard ML, which does not tell them apart either.
    return Keys.alias(
        TypeSystem.shadowName(name), type.key(), ImmutableList.of());
  }

  private Ast.Decl deduceDataTypeDeclType(
      Ast.DatatypeDecl datatypeDecl, PairList<Ast.IdPat, Term> termMap) {
    final List<Keys.DataTypeKey> keys = new ArrayList<>();
    final Set<String> declaring = new HashSet<>();
    for (Ast.DatatypeBind bind : datatypeDecl.binds) {
      declaring.add(bind.name.name);
    }
    for (Ast.DatatypeBind bind : datatypeDecl.binds) {
      // A constructor's argument type may not use a type variable that is not
      // in the head.
      final List<Ast.Type> bodyTypes = new ArrayList<>();
      for (Ast.TyCon tyCon : bind.tyCons) {
        if (tyCon.type != null) {
          bodyTypes.add(tyCon.type);
        }
      }
      checkBoundTyVars(bind.tyVars, bodyTypes);
      // Check that every type-constructor reference in a constructor's
      // argument type is bound and has the right number of arguments.
      for (Ast.Type bodyType : bodyTypes) {
        checkTypeConstructorArities(typeSystem, bodyType, declaring);
      }

      final KeyBuilder keyBuilder = declKeyBuilder();
      bind.tyVars.forEach(keyBuilder::toTypeKey);

      final PairList<String, Type.Key> tyCons = PairList.of();
      deduceDatatypeBindType(bind, tyCons);

      keys.add(
          Keys.datatype(
              bind.name.name,
              Keys.ordinals(keyBuilder.tyVarMap.size()),
              tyCons.toImmutableMap()));
    }
    final List<Type> types = typeSystem.dataTypes(keys);

    forEach(
        datatypeDecl.binds,
        types,
        (datatypeBind, type) -> {
          final DataType dataType =
              (DataType)
                  (type instanceof DataType ? type : ((ForallType) type).type);
          for (Ast.TyCon tyCon : datatypeBind.tyCons) {
            final Type tyConType;
            if (tyCon.type != null) {
              final Type.Key conKey = declKeyBuilder().toTypeKey(tyCon.type);
              tyConType =
                  typeSystem.fnType(conKey.toType(typeSystem), dataType);
            } else {
              tyConType = dataType;
            }
            termMap.add(
                (Ast.IdPat) ast.idPat(tyCon.pos(), tyCon.id.name),
                toTerm(tyConType, Subst.EMPTY));
            map.put(tyCon, toTerm(tyConType, Subst.EMPTY));
          }
        });

    map.put(datatypeDecl, toTerm(PrimitiveType.UNIT));
    return datatypeDecl;
  }

  /**
   * Checks that every type variable used in the body of a {@code type} or
   * {@code datatype} declaration is one of the type variables in the head.
   *
   * <p>For example, {@code datatype my_option = MY_NONE | MY_SOME of 'a} is
   * invalid because {@code 'a} is not declared in the head; you must write
   * {@code datatype 'a my_option = MY_NONE | MY_SOME of 'a}.
   *
   * @throws CompileException if {@code bodies} use a type variable that is not
   *     in {@code tyVars}
   */
  private static void checkBoundTyVars(
      List<Ast.TyVar> tyVars, Iterable<Ast.Type> bodies) {
    final Set<String> bound = new HashSet<>();
    tyVars.forEach(tyVar -> bound.add(tyVar.name));
    final Visitor visitor =
        new Visitor() {
          @Override
          protected void visit(Ast.TyVar tyVar) {
            if (!bound.contains(tyVar.name)) {
              throw new CompileException(
                  "unbound type variable in type declaration: " + tyVar.name,
                  false,
                  tyVar.pos());
            }
          }
        };
    bodies.forEach(body -> body.accept(visitor));
  }

  private Ast.Decl deduceOverDeclType(
      Ast.OverDecl overDecl, PairList<Ast.IdPat, Term> termMap) {
    map.put(overDecl, toTerm(PrimitiveType.UNIT));
    termMap.add(
        overDecl.pat,
        toTerm(typeSystem.lookup(BuiltIn.Datatype.OVERLOAD), Subst.EMPTY));
    return overDecl;
  }

  private Ast.Decl deduceValDeclType(
      TypeEnv e, Ast.ValDecl valDecl, PairList<Ast.IdPat, Term> termMap) {
    final Holder<TypeEnv> envHolder = Holder.of(e);
    final PairList<Ast.ValBind, Supplier<Variable>> map0 = PairList.of();
    //noinspection FunctionalExpressionCanBeFolded
    valDecl.valBinds.forEach(
        b -> map0.add(b, Suppliers.memoize(unifier::variable)::get));
    map0.forEach(
        (valBind, vPatSupplier) -> {
          // If recursive, bind each value (presumably a function) to its type
          // in the environment before we try to deduce the type of the
          // expression.
          if (valDecl.rec && valBind.pat instanceof Ast.IdPat) {
            envHolder.set(
                envHolder
                    .get()
                    .bind(((Ast.IdPat) valBind.pat).name, vPatSupplier.get()));
          }
        });
    final List<Ast.ValBind> valBinds = new ArrayList<>();
    final TypeEnv e2 = envHolder.get();
    map0.forEach(
        (valBind, vPatSupplier) ->
            valBinds.add(
                (Ast.ValBind)
                    deduceValBindType(
                        e2, valBind, termMap, vPatSupplier.get())));
    Ast.Decl node2 = valDecl.copy(valBinds);
    map.put(node2, toTerm(PrimitiveType.UNIT));
    return node2;
  }

  private void deduceDatatypeBindType(
      Ast.DatatypeBind datatypeBind, PairList<String, Type.Key> tyCons) {
    KeyBuilder keyBuilder = declKeyBuilder();
    for (Ast.TyCon tyCon : datatypeBind.tyCons) {
      tyCons.add(
          tyCon.id.name,
          tyCon.type == null ? Keys.dummy() : keyBuilder.toTypeKey(tyCon.type));
    }
  }

  /** Workspace for converting types to keys. */
  private static class KeyBuilder {
    final Map<String, Integer> tyVarMap = new HashMap<>();

    /**
     * Keys to use for names that the declaration being converted is about to
     * rebind, resolved from the environment before the declaration. Left as
     * names, they would later find the new definition and be self-referential.
     *
     * @see TypeResolver#displacedKey(String)
     */
    final ImmutableMap<String, Type.Key> displacedKeys;

    /**
     * How to resolve {@code typeof e}: the type of an expression is not known
     * syntactically, so a caller that knows it must say.
     *
     * <p>A caller that cannot uses {@link TypeResolver#rejectTypeof}. One that
     * can always finds a type: a {@code typeof} whose expression has none fails
     * while that expression is deduced, so it never reaches here.
     */
    final Function<Ast.ExpressionType, Type.Key> expKeys;

    KeyBuilder() {
      this(ImmutableMap.of(), TypeResolver::rejectTypeof);
    }

    KeyBuilder(
        Map<String, Type.Key> displacedKeys,
        Function<Ast.ExpressionType, Type.Key> expKeys) {
      this.displacedKeys = ImmutableMap.copyOf(displacedKeys);
      this.expKeys = expKeys;
    }

    /**
     * Converts a type name into a key, using the displaced definition if the
     * declaration being converted is about to rebind the name.
     */
    Type.Key nameKey(String name) {
      final Type.Key key = displacedKeys.get(name);
      return key != null ? key : Keys.name(name);
    }

    /** Converts an AST type into a type key. */
    Type.Key toTypeKey(Ast.Type type) {
      if (type instanceof Ast.CompositeType) {
        // See note in {@link TypeToTermConverter#typeTerm}; reaching here
        // would mean a stray composite type, which should already have been
        // rejected.
        throw new CompileException(
            "type-application argument list `(t1, ..., tn)` "
                + "must be followed by a type constructor name; "
                + "use `t1 * ... * tn` for a tuple type",
            false,
            type.pos());
      }
      switch (type.op) {
        case TUPLE_TYPE:
          final Ast.TupleType tupleType = (Ast.TupleType) type;
          return Keys.tuple(toTypeKeys(tupleType.types));

        case RECORD_TYPE:
          final Ast.RecordType recordType = (Ast.RecordType) type;
          final SortedMap<String, Type.Key> argNameTypes = mutableMap();
          final AtomicBoolean progressive = new AtomicBoolean(false);
          recordType.fieldTypes.forEach(
              (name, t) -> {
                if (name.equals(PROGRESSIVE_LABEL)) {
                  progressive.set(true);
                } else {
                  argNameTypes.put(name, toTypeKey(t));
                }
              });
          return progressive.get()
              ? Keys.progressiveRecord(argNameTypes)
              : Keys.record(argNameTypes);

        case FUNCTION_TYPE:
          final Ast.FunctionType functionType = (Ast.FunctionType) type;
          final Type.Key paramType = toTypeKey(functionType.paramType);
          final Type.Key resultType = toTypeKey(functionType.resultType);
          return Keys.fn(paramType, resultType);

        case NAMED_TYPE:
          final Ast.NamedType namedType = (Ast.NamedType) type;
          final List<Type.Key> typeList = toTypeKeys(namedType.types);
          if (namedType.name.equals(LIST_TY_CON) && typeList.size() == 1) {
            // TODO: make 'list' a regular generic type
            return Keys.list(typeList.get(0));
          }
          if (typeList.isEmpty()) {
            return nameKey(namedType.name);
          } else {
            return Keys.apply(nameKey(namedType.name), typeList);
          }

        case CHECKED_TYPE:
          // A checked type that is not named is keyed by its body and its
          // conditions, so two written the same way are the same type.
          final Ast.CheckedType checkedType = (Ast.CheckedType) type;
          return Keys.alias(
              "",
              toTypeKey(checkedType.type),
              ImmutableList.of(),
              checkedType.checks);

        case TY_VAR:
          final Ast.TyVar tyVar = (Ast.TyVar) type;
          return Keys.ordinal(
              tyVarMap.computeIfAbsent(tyVar.name, name -> tyVarMap.size()));

        case EXPRESSION_TYPE:
          final Ast.ExpressionType expressionType = (Ast.ExpressionType) type;
          return expKeys.apply(expressionType);

        default:
          throw new AssertionError(
              "cannot convert type " + type + " " + type.op);
      }
    }

    List<Type.Key> toTypeKeys(Iterable<? extends Ast.Type> types) {
      return transformEager(types, this::toTypeKey);
    }
  }

  /** Workspace for converting types to terms. */
  private class TypeToTermConverter {
    final Map<String, Variable> tyVarMap;
    final TypeEnv e;

    TypeToTermConverter(TypeEnv e, Map<String, Variable> tyVarMap) {
      this.e = e;
      this.tyVarMap = tyVarMap;
    }

    /** Converts an AST type into a type term. */
    Ast.Type typeTerm(Ast.Type type, Variable v) {
      if (type instanceof Ast.CompositeType) {
        // `(t1, ..., tn)` is only valid as the argument list of a parameterized
        // type, e.g. `(int, string) either`. The parser briefly represents it
        // as a composite type and {@link #type7} unwraps the list when an
        // identifier follows; reaching this point means no identifier
        // followed.
        throw new CompileException(
            "type-application argument list `(t1, ..., tn)` "
                + "must be followed by a type constructor name; "
                + "use `t1 * ... * tn` for a tuple type",
            false,
            type.pos());
      }
      switch (type.op) {
        case EXPRESSION_TYPE:
          final Ast.ExpressionType expressionType = (Ast.ExpressionType) type;
          final Ast.Exp exp2 = deduceExpType(e, expressionType.exp, v);
          return reg(expressionType.copy(exp2), v);

        case TUPLE_TYPE:
          final Ast.TupleType tupleType = (Ast.TupleType) type;
          final PairList<Ast.Type, Variable> typeTerms =
              typeTerms(tupleType.types);
          final Ast.Type tupleType2 = tupleType.copy(typeTerms.leftList());
          return reg(tupleType2, v, tupleTerm(typeTerms.rightList()));

        case RECORD_TYPE:
          final Ast.RecordType recordType = (Ast.RecordType) type;
          final SortedMap<String, Ast.Type> fieldTypes = mutableMap();
          final NavigableMap<String, Term> fieldTerms = mutableMap();
          final AtomicBoolean progressive = new AtomicBoolean(false);
          recordType.fieldTypes.forEach(
              (name, t) -> {
                if (name.equals(PROGRESSIVE_LABEL)) {
                  progressive.set(true);
                } else {
                  final Variable v3 = unifier.variable();
                  fieldTerms.put(name, v3);
                  fieldTypes.put(name, typeTerm(t, v3));
                }
              });
          final Ast.Type recordType2 = recordType.copy(fieldTypes);
          if (progressive.get()) {
            fieldTerms.put(PROGRESSIVE_LABEL, toTerm(PrimitiveType.UNIT));
          }
          return reg(recordType2, v, recordTerm(fieldTerms));

        case FUNCTION_TYPE:
          final Ast.FunctionType fnType = (Ast.FunctionType) type;
          final Variable v4 = unifier.variable();
          final Variable v5 = unifier.variable();
          final Ast.Type paramType = typeTerm(fnType.paramType, v4);
          final Ast.Type resultType = typeTerm(fnType.resultType, v5);
          final Ast.FunctionType fnType2 = fnType.copy(paramType, resultType);
          return reg(fnType2, v, fnTerm(v4, v5));

        case NAMED_TYPE:
          final Ast.NamedType namedType = (Ast.NamedType) type;
          final Type aliasType = typeSystem.lookupOpt(namedType.name);
          checkTypeConstructorArity(namedType, aliasType);
          checkTypeConstructorBound(namedType, aliasType);
          if (aliasType instanceof AliasType) {
            // An alias is a type function: substitute the use-site arguments
            // for the head type variables, then expand the body. For example,
            // given 'type 'a my_list = 'a list', 'int my_list' expands to
            // 'int list'.
            final AliasType alias = (AliasType) aliasType;
            final PairList<Ast.Type, Variable> argTerms =
                typeTerms(namedType.types);
            Subst subst = Subst.EMPTY;
            for (int i = 0; i < alias.parameterTypes.size(); i++) {
              subst =
                  subst.plus(
                      (TypeVar) alias.parameterTypes.get(i), argTerms.right(i));
            }
            final Term body = toTerm(alias.type, subst);
            final Term aliasTerm =
                aliasTerm(
                    alias.name,
                    body,
                    ImmutableList.copyOf(argTerms.rightList()));
            return reg(namedType.copy(argTerms.leftList()), v, aliasTerm);
          }

          final PairList<Ast.Type, Variable> typeTerms2 =
              typeTerms(namedType.types);
          final Term term;
          if (namedType.name.equals(LIST_TY_CON) && typeTerms2.size() == 1) {
            // TODO: make 'list' a regular generic type
            term = listTerm(typeTerms2.right(0));
          } else if (namedType.name.equals(BAG_TY_CON)
              && typeTerms2.size() == 1) {
            // Build a collection term so it matches bags from other sources.
            term = bagTerm(typeTerms2.right(0));
          } else if (typeTerms2.isEmpty()) {
            term = unifier.apply(namedType.name);
          } else {
            term = unifier.apply(namedType.name, typeTerms2.rightList());
          }
          final Ast.Type namedType2 = namedType.copy(typeTerms2.leftList());
          return reg(namedType2, v, term);

        case TY_VAR:
          final Ast.TyVar tyVar = (Ast.TyVar) type;
          final Variable v7 = tyVarMap.get(tyVar.name);
          if (v7 == null) {
            tyVarMap.put(tyVar.name, v);
          } else {
            equiv(v, v7);
          }
          return tyVar;

        default:
          if (true) {
            final Type theType = toType(type, typeSystem);
            final Term term2 = toTerm(theType, Subst.EMPTY);
            return reg(type, v, term2);
          }
          throw new AssertionError(
              format("unknown kind of type: %s %s", type.op, type));
      }
    }

    private PairList<Ast.Type, Variable> typeTerms(List<Ast.Type> types) {
      final PairList<Ast.Type, Variable> typeTerms = PairList.of();
      for (Ast.Type t : types) {
        final Variable v = unifier.variable();
        typeTerms.add(typeTerm(t, v), v);
      }
      return typeTerms;
    }
  }

  /**
   * Converts a function declaration to a value declaration. In other words,
   * {@code fun} is syntactic sugar, and this is the de-sugaring machine.
   *
   * <p>For example, {@code fun inc x = x + 1} becomes {@code val rec inc = fn x
   * => x + 1}.
   *
   * <p>If there are multiple arguments, there is one {@code fn} for each
   * argument: {@code fun sum x y = x + y} becomes {@code val rec sum = fn x =>
   * fn y => x + y}.
   *
   * <p>If there are multiple clauses, we generate {@code case}:
   *
   * <pre>
   * {@code fun gcd a 0 = a | gcd a b = gcd b (a mod b)}
   * </pre>
   *
   * <p>becomes
   *
   * <pre>{@code val rec gcd = fn x => fn y =>
   * case (x, y) of
   *     (a, 0) => a
   *   | (a, b) = gcd b (a mod b)}</pre>
   */
  private Ast.ValDecl toValDecl(TypeEnv e, Ast.FunDecl funDecl) {
    final List<Ast.ValBind> valBindList = new ArrayList<>();
    for (Ast.FunBind funBind : funDecl.funBinds) {
      valBindList.add(toValBind(e, funBind));
      registerMethod(funBind);
    }
    return ast.valDecl(funDecl.pos(), true, false, valBindList);
  }

  /**
   * Records whether a function is a method (first parameter named {@code
   * self}).
   */
  private void registerMethod(Ast.FunBind funBind) {
    if (funBind.matchList.isEmpty()) {
      return;
    }
    final List<Ast.Pat> patList = funBind.matchList.get(0).patList;
    if (patList.isEmpty()) {
      return;
    }
    final Ast.Pat first = unwrapPat(patList.get(0));
    if (first instanceof Ast.IdPat && ((Ast.IdPat) first).name.equals("self")) {
      methodNames.add(funBind.name);
    } else if (first instanceof Ast.TuplePat) {
      final Ast.TuplePat tp = (Ast.TuplePat) first;
      if (!tp.args.isEmpty()) {
        final Ast.Pat firstTupleElem = unwrapPat(tp.args.get(0));
        if (firstTupleElem instanceof Ast.IdPat
            && ((Ast.IdPat) firstTupleElem).name.equals("self")) {
          methodNames.add(funBind.name);
          methodTupleNames.add(funBind.name);
        }
      }
    }
  }

  /** Unwraps an annotated pattern to get the underlying pattern. */
  private static Ast.Pat unwrapPat(Ast.Pat pat) {
    while (pat instanceof Ast.AnnotatedPat) {
      pat = ((Ast.AnnotatedPat) pat).pat;
    }
    return pat;
  }

  private Ast.ValBind toValBind(TypeEnv e, Ast.FunBind funBind) {
    final List<Ast.Pat> vars;
    Ast.Exp exp;
    Ast.Type returnType = null;
    if (funBind.matchList.size() == 1) {
      final Ast.FunMatch funMatch = funBind.matchList.get(0);
      exp = funMatch.exp;
      vars = funMatch.patList;
      returnType = funMatch.returnType;
    } else {
      final List<String> varNames =
          MapList.of(
              funBind.matchList.get(0).patList.size(), index -> "v" + index);
      vars = transformEager(varNames, v -> ast.idPat(Pos.ZERO, v));
      final List<Ast.Match> matchList = new ArrayList<>();
      Pos prevReturnTypePos = null;
      for (Ast.FunMatch funMatch : funBind.matchList) {
        matchList.add(
            ast.match(
                funMatch.pos(), patTuple(e, funMatch.patList), funMatch.exp));
        if (funMatch.returnType != null) {
          if (returnType != null && !returnType.equals(funMatch.returnType)) {
            throw new CompileException(
                "parameter or result constraints of "
                    + "clauses don't agree [tycon mismatch]",
                false,
                requireNonNull(prevReturnTypePos).plus(funMatch.pos()));
          }
          returnType = funMatch.returnType;
          prevReturnTypePos = funMatch.pos();
        }
      }
      exp = ast.caseOf(Pos.sum(matchList), idTuple(varNames), matchList);
    }
    if (returnType != null) {
      exp = ast.annotatedExp(exp.pos(), exp, returnType);
    }
    final Pos pos = funBind.pos();
    for (Ast.Pat var : Lists.reverse(vars)) {
      exp = ast.fn(pos, ast.match(pos, var, exp));
    }
    return ast.valBind(pos, ast.idPat(pos, funBind.name), exp);
  }

  /**
   * Converts a list of variable names to a variable or tuple.
   *
   * <p>For example, ["x"] becomes "{@code x}" (an {@link Ast.Id}), and ["x",
   * "y"] becomes "{@code (x, y)}" (a {@link Ast.Tuple} of {@link Ast.Id Ids}).
   */
  private static Ast.Exp idTuple(List<String> vars) {
    final List<Ast.Id> idList = Lists.transform(vars, v -> ast.id(Pos.ZERO, v));
    if (idList.size() == 1) {
      return idList.get(0);
    }
    return ast.tuple(Pos.ZERO, idList);
  }

  /** Converts a list of patterns to a singleton pattern or tuple pattern. */
  @SuppressWarnings("SwitchStatementWithTooFewBranches")
  private Ast.Pat patTuple(TypeEnv e, List<Ast.Pat> patList) {
    final List<Ast.Pat> list2 = new ArrayList<>();
    for (int i = 0; i < patList.size(); i++) {
      final Ast.Pat pat = patList.get(i);
      switch (pat.op) {
        case ID_PAT:
          final Ast.IdPat idPat = (Ast.IdPat) pat;
          if (e.has(idPat.name) && typeSystem.lookupTyCon(idPat.name) != null) {
            final Term term =
                e.get(typeSystem, idPat.name, TypeEnv.oops(idPat));
            if (term instanceof Sequence
                && ((Sequence) term).operator.equals(FN_TY_CON)) {
              list2.add(
                  ast.conPat(
                      idPat.pos(),
                      ast.id(idPat.pos(), idPat.name),
                      patList.get(++i)));
            } else {
              list2.add(
                  ast.con0Pat(idPat.pos(), ast.id(idPat.pos(), idPat.name)));
            }
            break;
          }
          // fall through
        default:
          list2.add(pat);
      }
    }
    if (list2.size() == 1) {
      return list2.get(0);
    } else {
      return ast.tuplePat(Pos.sum(list2), list2);
    }
  }

  /**
   * Derives a type term for a pattern, collecting the names of pattern
   * variables.
   *
   * <p>Unlike {@link #deduceExpType(TypeEnv, Ast.Exp, Variable)}, return is
   * {@code void}, because the pattern is never modified.
   *
   * @param e Compile-time environment
   * @param pat Pattern AST
   * @param termMap Map from names to bound terms, populated by this method
   * @param labelNames List of names of labels in this pattern and sibling
   *     patterns in a {@code |} match, or null if not a record pattern
   * @param v Type variable that this method should equate the type term that it
   *     derives for this pattern
   * @param accessor Function that, given the term for the type of the
   *     expression that this pattern is applied to, returns the type of this
   *     sub-pattern
   */
  private Ast.Pat deducePatType(
      TypeEnv e,
      Ast.Pat pat,
      Consumer<PatTerm> termMap,
      @Nullable NavigableSet<String> labelNames,
      Variable v,
      UnaryOperator<Term> accessor) {
    final Ast.Pat pat2;
    switch (pat.op) {
      case BOOL_LITERAL_PAT:
        return reg(pat, v, toTerm(PrimitiveType.BOOL));

      case CHAR_LITERAL_PAT:
        checkCharLiteral(pat);
        return reg(pat, v, toTerm(PrimitiveType.CHAR));

      case INT_LITERAL_PAT:
        checkLiteralRange(pat, PrimitiveType.INT);
        return reg(pat, v, toTerm(PrimitiveType.INT));

      case REAL_LITERAL_PAT:
        return reg(pat, v, toTerm(PrimitiveType.REAL));

      case STRING_LITERAL_PAT:
        return reg(pat, v, toTerm(PrimitiveType.STRING));

      case WORD_LITERAL_PAT:
        checkLiteralRange(pat, PrimitiveType.WORD);
        return reg(pat, v, toTerm(PrimitiveType.WORD));

      case ID_PAT:
        final Ast.IdPat idPat = (Ast.IdPat) pat;
        final TypeCon typeCon = typeSystem.lookupTyCon(idPat.name);
        if (typeCon != null) {
          // It is a zero argument constructor, e.g. the LESS constructor of the
          // 'order' type.
          return reg(pat, v, toTerm(typeCon.dataType, Subst.EMPTY));
        }
        termMap.accept(new PatTerm(idPat, v, accessor));
        // fall through

      case WILDCARD_PAT:
        return reg(pat, v);

      case AS_PAT:
        final Ast.AsPat asPat = (Ast.AsPat) pat;
        termMap.accept(new PatTerm(asPat.id, v, accessor));
        pat2 = deducePatType(e, asPat.pat, termMap, null, v, accessor);
        return reg(asPat.copy(asPat.id, pat2), v);

      case ANNOTATED_PAT:
        final Ast.AnnotatedPat annotatedPat = (Ast.AnnotatedPat) pat;
        pat2 = deducePatType(e, annotatedPat.pat, termMap, null, v, accessor);
        final Ast.Type type2 = deduceTypeType(e, annotatedPat.type, v);
        final Ast.AnnotatedPat annotatedPat2 = annotatedPat.copy(pat2, type2);
        return reg(annotatedPat2, v);

      case TUPLE_PAT:
        final PairList<Ast.Pat, Term> typeTerms = PairList.of();
        final Ast.TuplePat tuplePat = (Ast.TuplePat) pat;
        tuplePat.forEachArg(
            (arg, i) -> {
              final Variable vArg = unifier.variable();
              final UnaryOperator<Term> accessor2 =
                  term -> ((Sequence) accessor.apply(term)).terms.get(i);
              final Ast.Pat arg2 =
                  deducePatType(e, arg, termMap, null, vArg, accessor2);
              typeTerms.add(arg2, vArg);
            });
        final Ast.TuplePat tuplePat2 = tuplePat.copy(typeTerms.leftList());
        return reg(tuplePat2, v, tupleTerm(typeTerms.rightList()));

      case RECORD_PAT:
        // First, determine the set of field names.
        //
        // If the pattern is in a 'case', we know the field names from the
        // argument. But if we are in a function, we require at least one of the
        // patterns to not be a wildcard and not have an ellipsis. For example,
        // in
        //
        //  fun f {a=1,...} = 1 | f {b=2,...} = 2
        //
        // we cannot deduce whether a 'c' field is allowed.
        final Ast.RecordPat recordPat = (Ast.RecordPat) pat;
        final NavigableMap<String, Term> labelTerms = mutableMap();
        if (labelNames == null) {
          labelNames = new TreeSet<>(recordPat.args.keySet());
        }
        final SortedMap<String, Ast.Pat> args = mutableMap();
        forEachIndexed(
            labelNames,
            (labelName, i) -> {
              final Variable vArg = unifier.variable();
              labelTerms.put(labelName, vArg);
              final Ast.Pat arg = recordPat.args.get(labelName);
              if (arg != null) {
                final UnaryOperator<Term> accessor2 =
                    fieldAccessor(accessor, labelName, i);
                final Ast.Pat arg2 =
                    deducePatType(e, arg, termMap, null, vArg, accessor2);
                args.put(labelName, arg2);
              }
            });
        final Ast.RecordPat recordPat2 =
            recordPat.copy(recordPat.ellipsis, args);
        final Term recordTerm = recordTerm(labelTerms);
        if (!recordPat2.ellipsis) {
          return reg(recordPat2, v, recordTerm);
        }
        final Variable v2 = unifier.variable();
        equiv(v2, recordTerm);
        actionMap.put(
            v,
            (v3, t, substitution, termPairs) -> {
              // We now know the type of the source record, say
              // "{a: int, b: real}". So, now we can fill out the ellipsis.
              assert v == v3;
              final Term t2 = unaliasTerm(t);
              if (t2 instanceof Sequence) {
                final Sequence sequence = (Sequence) t2;
                final List<String> fieldList = fieldList(sequence);
                if (fieldList != null) {
                  final NavigableMap<String, Term> labelTerms2 = mutableMap();
                  forEachIndexed(
                      fieldList,
                      (fieldName, i) -> {
                        if (labelTerms.containsKey(fieldName)) {
                          labelTerms2.put(fieldName, sequence.terms.get(i));
                        }
                      });
                  final Term result2 = substitution.resolve(v2);
                  final Term term2 = recordTerm(labelTerms2);
                  termPairs.accept(result2, term2);
                }
              }
            });
        return reg(recordPat2, v);

      case CON_PAT:
        final Ast.ConPat conPat = (Ast.ConPat) pat;
        // e.g. "SOME x" has type "int option"; "x" has type "int".
        final TypeCon typeCon1 = typeSystem.lookupTyCon(conPat.tyCon.name);
        if (typeCon1 == null) {
          // The parser reads "Foo x" in a pattern as a constructor applied to
          // an argument, whatever "Foo" turns out to be, so an unbound name
          // arrives here rather than being caught as an unbound variable.
          throw new CompileException(
              "unbound constructor: " + conPat.tyCon.name,
              false,
              conPat.tyCon.pos());
        }
        final DataType dataType = typeCon1.dataType;
        final Type argType = typeCon1.argTypeKey.toType(typeSystem);
        final Variable vArg = unifier.variable();
        pat2 = deducePatType(e, conPat.pat, termMap, null, vArg, t -> vArg);
        final Term argTerm = toTerm(argType, Subst.EMPTY);
        equiv(vArg, argTerm);
        final Term term = toTerm(dataType, Subst.EMPTY);
        if (argType instanceof TypeVar) {
          // E.g. Suppose arg is "NODE 'b"
          // (therefore argType is "'b", argTerm is "T7"),
          // datatype is "('a,'b) tree"
          // (therefore term is "tree(T8,T9)").
          // We can say that argTerm (T7) is equivalent to
          // the second type parameter (T9).
          // It is sufficient to make vArg equivalent to T9.
          //
          // TODO: handle more complex types, e.g. "NODE (int * 'b)"
          final Sequence sequence = (Sequence) term;
          final TypeVar typeVar = (TypeVar) argType;
          equiv(vArg, sequence.terms.get(typeVar.ordinal));
        }
        return reg(conPat.copy(conPat.tyCon, pat2), v, term);

      case CON0_PAT:
        final Ast.Con0Pat con0Pat = (Ast.Con0Pat) pat;
        final TypeCon typeCon2 =
            requireNonNull(typeSystem.lookupTyCon(con0Pat.tyCon.name));
        return reg(con0Pat, v, toTerm(typeCon2.dataType, Subst.EMPTY));

      case LIST_PAT:
        final Ast.ListPat listPat = (Ast.ListPat) pat;
        final List<Ast.Pat> argList = new ArrayList<>();
        final Variable vArg2 = unifier.variable();
        for (Ast.Pat arg : listPat.args) {
          argList.add(deducePatType(e, arg, termMap, null, vArg2, t -> vArg2));
        }
        return reg(listPat.copy(argList), v, listTerm(vArg2));

      case CONS_PAT:
        final Variable elementType = unifier.variable();
        final Ast.InfixPat call = (Ast.InfixPat) pat;
        final Ast.Pat p0 =
            deducePatType(
                e, call.p0, termMap, null, elementType, t -> elementType);
        final Ast.Pat p1 =
            deducePatType(e, call.p1, termMap, null, v, accessor);
        return reg(call.copy(p0, p1), v, listTerm(elementType));

      default:
        throw new AssertionError("cannot deduce type for pattern " + pat.op);
    }
  }

  /** Registers an infix operator whose type is a given type. */
  private Ast.Exp infix(TypeEnv e, Ast.InfixCall call, Variable v, Type type) {
    final Term term = toTerm(type, Subst.EMPTY);
    final Ast.Exp a0 = deduceExpType(e, call.a0, v);
    final Ast.Exp a1 = deduceExpType(e, call.a1, v);
    return reg(call.copy(a0, a1), v, term);
  }

  /** Registers an infix operator. */
  private Ast.Exp infix(TypeEnv e, Ast.InfixCall call, Variable v) {
    // Special case: 'x elem [r1, r2, ...]' (where the RHS contains range
    // items) is rewritten to
    //   Range.contains r1 x orelse Range.contains r2 x orelse ...
    // This avoids materializing the list, which may be infinite (e.g.
    // '5 elem [0..]' or 'x elem [0.0 ..^ 1.0]').
    if ((call.op == Op.ELEM || call.op == Op.NOT_ELEM)
        && call.a1 instanceof Ast.RangeList) {
      return elemOnRangeList(e, call, v);
    }
    Ast.Id id = ast.id(call.pos(), requireNonNull(call.op.opName));
    Ast.Tuple arg = ast.tuple(call.pos(), ImmutableList.of(call.a0, call.a1));
    return deduceExpType(e, ast.apply(id, arg), v);
  }

  /**
   * Desugars {@code x elem [r1, r2, ...]} (and {@code notelem}) into a chain of
   * {@code Range.contains} calls combined with {@code orelse}.
   */
  private Ast.Exp elemOnRangeList(TypeEnv e, Ast.InfixCall call, Variable v) {
    final Ast.RangeList rangeList = (Ast.RangeList) call.a1;
    final Pos pos = call.pos();
    final Ast.Exp x = call.a0;
    final Ast.Exp result;
    if (rangeList.items.isEmpty()) {
      result = ast.boolLiteral(pos, call.op == Op.NOT_ELEM);
    } else {
      Ast.Exp disjunction = null;
      for (Ast.RangeListItem item : rangeList.items) {
        final Ast.Exp rangeExp = rangeItemToExp(pos, item);
        final Ast.Exp containsCurried =
            ast.apply(
                ast.recordSelector(pos, "contains"), ast.id(pos, "Range"));
        final Ast.Exp test = ast.apply(ast.apply(containsCurried, rangeExp), x);
        disjunction =
            (disjunction == null) ? test : ast.orElse(disjunction, test);
      }
      // The list is not empty, so the loop assigned 'disjunction'.
      final Ast.Exp disjunction2 = requireNonNull(disjunction);
      result =
          (call.op == Op.NOT_ELEM)
              ? ast.apply(ast.id(pos, "not"), disjunction2)
              : disjunction2;
    }
    return deduceExpType(e, result, v);
  }

  /** Registers a prefix operator. */
  private Ast.Exp prefix(TypeEnv e, Ast.PrefixCall call, Variable v) {
    Ast.Id id = ast.id(call.pos(), requireNonNull(call.op.opName));
    return deduceExpType(e, ast.apply(id, call.a), v);
  }

  /** Converts a term to a variable. */
  private Variable toVariable(Term term) {
    if (term instanceof Variable) {
      return (Variable) term;
    }
    return equiv(unifier.variable(), term);
  }

  /** Declares that a term is equivalent to a variable. */
  private Variable equiv(Variable v, Term term) {
    if (!v.equals(term)) {
      terms.add(new TermVariable(term, v));
    }
    return v;
  }

  /** Creates a collection term {@code collection(elem, orderedness)}. */
  private Sequence collectionTerm(Term elem, Term orderedness) {
    return unifier.apply(COLLECTION_TY_CON, elem, orderedness);
  }

  private Sequence listTerm(Term term) {
    return collectionTerm(term, unifier.atom(ORDERED));
  }

  private Sequence bagTerm(Term term) {
    return collectionTerm(term, unifier.atom(UNORDERED));
  }

  private Sequence optionTerm(Term term) {
    return unifier.apply(OPTION_TY_CON, term);
  }

  private Sequence fnTerm(Term arg, Term result) {
    return unifier.apply(FN_TY_CON, arg, result);
  }

  /**
   * Creates a term for a type alias.
   *
   * <p>The first argument is the expanded body, so that the unifier can
   * head-reduce by replacing the term with {@code terms.get(0)}; the rest are
   * the alias's arguments, which {@link TypeMap} needs to rebuild the {@link
   * AliasType}.
   */
  private Sequence aliasTerm(
      String name, Term body, List<? extends Term> args) {
    final List<Term> terms = new ArrayList<>();
    terms.add(body);
    terms.addAll(args);
    return unifier.apply(ALIAS_TY_CON + ":" + name, terms);
  }

  /**
   * Returns the name a checked type that has none is known by in a term.
   *
   * <p>It is derived from the conditions, and from nothing else, so that it is
   * the same wherever the same conditions are written -- which is what decides
   * whether two checked types are the same type. The body is not in it; the
   * term carries the body as its first argument, so two terms with these
   * conditions unify only if their bodies do.
   */
  static String unnamedCheckName(List<Ast.Fn> checks) {
    final StringBuilder b = new StringBuilder("$check");
    checks.forEach(c -> c.appendMatchList(b, ":"));
    return b.toString();
  }

  /** Returns whether a term is a type alias, as built by {@link #aliasTerm}. */
  static boolean isAliasTerm(Term term) {
    return term instanceof Sequence
        && ((Sequence) term).operator.startsWith(ALIAS_TY_CON + ":");
  }

  /** Returns the name of an alias term. */
  static String aliasTermName(Sequence sequence) {
    return sequence.operator.substring(ALIAS_TY_CON.length() + 1);
  }

  /**
   * Expands a term until it is not an alias term.
   *
   * <p>An alias is transparent, so anything that reads a term's structure --
   * asking what fields a record has, say -- must look through it. An alias
   * term's first argument is its body.
   */
  static Term unaliasTerm(Term term) {
    while (isAliasTerm(term)) {
      term = ((Sequence) term).terms.get(0);
    }
    return term;
  }

  private Term recordTerm(NavigableMap<String, ? extends Term> labelTypes) {
    final NavigableSet<String> labels = labelTypes.navigableKeySet();
    if (TypeSystem.areContiguousIntegers(labels) && labelTypes.size() != 1) {
      return tupleTerm(labelTypes.values());
    }
    return unifier.apply(recordLabel(labels), labelTypes.values());
  }

  private Term tupleTerm(Collection<? extends Term> types) {
    if (types.isEmpty()) {
      return toTerm(PrimitiveType.UNIT);
    }
    return unifier.apply(TUPLE_TY_CON, types);
  }

  private List<Term> toTerms(List<? extends Type> types, Subst subst) {
    return transformEager(types, type -> toTerm(type, subst));
  }

  private List<Term> toTerms(Collection<? extends Type> types, Subst subst) {
    return transformEager(types, type -> toTerm(type, subst));
  }

  private Term toTerm(PrimitiveType type) {
    return unifier.atom(type.moniker);
  }

  private Term toTerm(Type type, Subst subst) {
    switch (type.op()) {
      case ID:
        return toTerm((PrimitiveType) type);
      case TY_VAR:
        final Variable variable = subst.get((TypeVar) type);
        return variable != null ? variable : unifier.variable();
      case ALIAS_TYPE:
        // An alias survives inference, as in Standard ML, so that '[n]' where
        // 'n: t' has type 't list'. The term carries the expanded body as its
        // first argument, and the unifier expands it -- head-reduction --
        // only when it meets a term with a different operator.
        final AliasType aliasType = (AliasType) type;
        String aliasName = aliasType.name;
        if (aliasName.isEmpty() && !aliasType.checks.isEmpty()) {
          // A checked type that is not named has no name to look up by, so
          // give it one derived from its conditions, and remember them for
          // TypeMap to convert back.
          aliasName = unnamedCheckName(aliasType.checks);
          unnamedChecks.put(aliasName, aliasType.checks);
        }
        return aliasTerm(
            aliasName,
            toTerm(aliasType.type, subst),
            toTerms(aliasType.arguments, subst));
      case DATA_TYPE:
        final DataType dataType = (DataType) type;
        if (dataType.name.equals(BAG_TY_CON)) {
          assert dataType.arguments.size() == 1;
          return bagTerm(toTerm(dataType.elementType(), subst));
        }
        if (dataType.name.equals(COLLECTION_TY_CON)) {
          // The orderedness is a variable, so the use decides whether the
          // collection is a list or a bag. Where nothing decides, reading the
          // term back gives a bag.
          //
          // Collections of the same element type in one instantiation share
          // it, so that a function from a collection to a collection returns
          // what it was given: "iterate" applied to a list returns a list.
          assert dataType.arguments.size() == 1;
          final Map<Type, Variable> orderedness = subst.orderedness();
          final Variable ordered =
              orderedness == null
                  ? unifier.variable()
                  : orderedness.computeIfAbsent(
                      dataType.elementType(), t -> unifier.variable());
          return collectionTerm(toTerm(dataType.elementType(), subst), ordered);
        }
        // A term identifies a datatype by name, so a datatype whose name now
        // belongs to something else could not be recovered from the term.
        // Remember it, for TypeMap to convert back.
        if (typeSystem.isDisplaced(dataType)) {
          displacedTypes.put(dataType.name(), dataType);
        }
        return unifier.apply(
            dataType.name(), toTerms(dataType.arguments, subst));
      case FUNCTION_TYPE:
        final FnType fnType = (FnType) type;
        return fnTerm(
            toTerm(fnType.paramType, subst), toTerm(fnType.resultType, subst));
      case TUPLE_TYPE:
        final TupleType tupleType = (TupleType) type;
        return tupleTerm(transform(tupleType.argTypes, t -> toTerm(t, subst)));
      case RECORD_TYPE:
        final RecordType recordType = (RecordType) type;
        SortedMap<String, Type> argNameTypes = recordType.argNameTypes;
        if (recordType.isProgressive()) {
          argNameTypes = new TreeMap<>(argNameTypes);
          argNameTypes.put(PROGRESSIVE_LABEL, PrimitiveType.UNIT);
        }
        @SuppressWarnings({"rawtypes", "unchecked"})
        final NavigableSet<String> labels =
            (NavigableSet) argNameTypes.keySet();
        final String result;
        if (labels.isEmpty()) {
          result = PrimitiveType.UNIT.name();
        } else if (TypeSystem.areContiguousIntegers(labels)) {
          result = TUPLE_TY_CON;
        } else {
          result = recordLabel(labels);
        }
        final List<Term> args = toTerms(argNameTypes.values(), subst);
        return unifier.apply(result, args);
      case LIST:
        return listTerm(toTerm(type.elementType(), subst));
      case FORALL_TYPE:
        final ForallType forallType = (ForallType) type;
        Subst subst2 = subst.instantiating();
        for (int i = 0; i < forallType.parameterCount; i++) {
          subst2 = subst2.plus(typeSystem.typeVariable(i), unifier.variable());
        }
        return toTerm(forallType.type, subst2);
      case MULTI_TYPE:
        // We cannot convert an overloaded type into a term; it would have to
        // be a term plus constraint(s). Luckily, this method is called only
        // to generate a plausible type for a record such as the Relational
        // structure, so it works if we just return the first type.
        final MultiType multiType = (MultiType) type;
        return toTerm(multiType.types.get(0), subst);
      case QUALIFIED_TYPE:
        // Instantiating a qualified type: re-create each predicate's overload
        // constraint (with fresh variables for each candidate instance), so
        // that it is resolved or re-deferred at this use site. The predicate's
        // own variables are shared with the body via 'subst'.
        final QualifiedType qualifiedType = (QualifiedType) type;
        for (QualifiedType.Predicate predicate : qualifiedType.predicates) {
          final FnType predFn = (FnType) predicate.type;
          final Variable argVar = toVariable(toTerm(predFn.paramType, subst));
          final Variable resultVar =
              toVariable(toTerm(predFn.resultType, subst));
          final PairList<Term, Term> argResults = PairList.of();
          for (Type candidate : predicate.candidates) {
            final FnType candFn = (FnType) candidate;
            final Subst candSubst = freshSubst(candidate);
            argResults.add(
                toTerm(candFn.paramType, candSubst),
                toTerm(candFn.resultType, candSubst));
          }
          constrain(predicate.name, argVar, resultVar, argResults);
        }
        return toTerm(qualifiedType.type, subst);
      default:
        throw new AssertionError("unknown type: " + type.moniker());
    }
  }

  /**
   * Returns a substitution that maps each type variable in {@code type} to a
   * fresh unifier variable, so that a stored (closed) type can be instantiated
   * with variables that do not clash with any others.
   */
  private Subst freshSubst(Type type) {
    final Set<Integer> ordinals = new LinkedHashSet<>();
    type.accept(
        new TypeVisitor<Void>() {
          @Override
          public Void visit(TypeVar typeVar) {
            ordinals.add(typeVar.ordinal);
            return null;
          }
        });
    Subst s = Subst.EMPTY;
    for (int ordinal : ordinals) {
      s = s.plus(typeSystem.typeVariable(ordinal), unifier.variable());
    }
    return s;
  }

  /** Empty type environment. */
  enum EmptyTypeEnv implements TypeEnv {
    INSTANCE;

    @Override
    public Term get(
        TypeSystem typeSystem,
        String name,
        Function<String, RuntimeException> exceptionFactory) {
      throw exceptionFactory.apply(name);
    }

    @Override
    public boolean has(String name) {
      return false;
    }

    @Override
    public @Nullable Type getTypeOpt(String name) {
      return null;
    }

    @Override
    public String toString() {
      return "[]";
    }
  }

  /** Deduces the type of an identifier. */
  private Ast.Exp deduceIdType(TypeEnv e, Ast.Id id, Variable v) {
    final Term term = e.get(typeSystem, id.name, TypeEnv.unbound(id));
    final @Nullable BindTypeEnv binder = localBinder(e, id.name);
    if (binder != null) {
      localIds.put(id, binder);
    }
    if (binder == null
        && id.name.equals(BuiltIn.ABS.mlName)
        && !appliedIds.contains(id)) {
      // "abs", used as a value, is int -> int unless its use says otherwise,
      // like "op ~"; but not if a declaration has shadowed it. (When "abs" is
      // applied, its argument decides.)
      final Binding binding = env.getOpt(id.name);
      if (binding != null && binding.builtIn) {
        preferredOverload(BuiltIn.ABS, v);
      }
    }
    return reg(id, v, term);
  }

  /**
   * Returns the environment that binds {@code name}, in environment {@code e},
   * if it is a variable bound in the declaration being deduced; or null if it
   * is a value declared before it.
   */
  private @Nullable BindTypeEnv localBinder(TypeEnv e, String name) {
    for (TypeEnv e2 = e;
        e2 != rootTypeEnv && e2 instanceof BindTypeEnv;
        e2 = ((BindTypeEnv) e2).parent) {
      if (((BindTypeEnv) e2).definedName.equals(name)) {
        return (BindTypeEnv) e2;
      }
    }
    return null;
  }

  /**
   * Records the expression of each variable that a {@code val} declaration
   * binds, so that if the variable is a part of {@code file}, as {@code w} is
   * in {@code let val w = file.wordle in w.words end}, the fields read from it
   * can be learned. {@code e} is the environment after the declaration, and
   * {@code e0} the environment before.
   */
  private void recordLocalExps(TypeEnv e, TypeEnv e0, Ast.Decl decl) {
    while (decl instanceof Ast.AttributedDecl) {
      decl = ((Ast.AttributedDecl) decl).decl;
    }
    if (!(decl instanceof Ast.ValDecl) || ((Ast.ValDecl) decl).rec) {
      return;
    }
    for (Ast.ValBind valBind : ((Ast.ValDecl) decl).valBinds) {
      if (valBind.pat instanceof Ast.IdPat) {
        final String name = ((Ast.IdPat) valBind.pat).name;
        final @Nullable BindTypeEnv binder = localBinder(e, name);
        if (binder != null && localBinder(e0, name) != binder) {
          localExps.put(binder, valBind.exp);
        }
      }
    }
  }

  /** Type environment. */
  interface TypeEnv {
    /**
     * Returns a term for the variable with a given name, creating if necessary.
     */
    Term get(
        TypeSystem typeSystem,
        String name,
        Function<String, RuntimeException> exceptionFactory);

    /**
     * Returns the datatype of a variable, or null if no type is known.
     *
     * <p>Generally, type is known for built-in values but not for values in
     * this compilation unit.
     */
    @Nullable
    Type getTypeOpt(String name);

    /** Returns the number of times a name is bound. */
    default int count(String name) {
      return 0;
    }

    /** Collects terms that are instance of {@code name}. */
    default void collectInstances(
        TypeSystem typeSystem, String name, Consumer<Term> consumer) {}

    /**
     * Returns whether a variable of the given name is defined in this
     * environment.
     */
    boolean has(String name);

    /** Returns whether a given name is overloaded in this environment. */
    default boolean hasOverloaded(String name) {
      return false;
    }

    default TypeEnv bind(
        String name, Kind kind, Function<TypeSystem, Term> termFactory) {
      return new BindTypeEnv(name, kind, termFactory, this);
    }

    default TypeEnv bind(String name, Kind kind, Term term) {
      return bind(name, kind, new SimpleTermFactory(term));
    }

    default TypeEnv bind(String name, Term term) {
      return bind(name, getKind(name, term), new SimpleTermFactory(term));
    }

    default Kind getKind(String name, Term term) {
      if (term instanceof Sequence
          && ((Sequence) term).operator.equals(OVERLOAD_TY_CON)) {
        return Kind.OVER;
      } else if (hasOverloaded(name)) {
        return Kind.INST;
      } else {
        return Kind.VAL;
      }
    }

    /** Exception factory where a missing symbol is an internal error. */
    static Function<String, RuntimeException> oops(AstNode node) {
      return name -> new RuntimeException("oops, should have " + node);
    }

    /**
     * Exception factory where a missing symbol is because we are not in a
     * query.
     */
    static Function<String, RuntimeException> onlyValidInQuery(AstNode node) {
      return name ->
          new CompileException(
              "'" + node + "' is only valid in a query", false, node.pos());
    }

    /**
     * Exception factory where a missing symbol is because we are not in a
     * {@code compute} clause.
     */
    static Function<String, RuntimeException> onlyValidInCompute(AstNode node) {
      return name ->
          new CompileException(
              "'" + node + "' is only valid in a 'compute' clause",
              false,
              node.pos());
    }

    /** Exception factory where a missing symbol is a user error. */
    static Function<String, RuntimeException> unbound(Ast.Exp id) {
      return name ->
          new CompileException(
              "unbound variable or constructor: " + name, false, id.pos());
    }

    default TypeEnv bindAll(Iterable<Map.Entry<String, Term>> nameTerms) {
      TypeEnv e = this;
      for (Map.Entry<String, Term> pair : nameTerms) {
        e = e.bind(pair.getKey(), pair.getValue());
      }
      return e;
    }
  }

  /** Type environment based on an {@link Environment}. */
  private class EnvironmentTypeEnv implements TypeEnv {
    private final Environment env;
    private final TypeEnv parent;

    EnvironmentTypeEnv(Environment env, TypeEnv parent) {
      this.env = requireNonNull(env);
      this.parent = requireNonNull(parent);
    }

    @Override
    public Term get(
        TypeSystem typeSystem,
        String name,
        Function<String, RuntimeException> exceptionFactory) {
      Binding binding = env.getOpt(name);
      if (binding != null) {
        return toTerm(binding.id.type, Subst.EMPTY);
      }
      return parent.get(typeSystem, name, exceptionFactory);
    }

    @Override
    public boolean has(String name) {
      return env.getOpt(name) != null || parent.has(name);
    }

    @Override
    public boolean hasOverloaded(String name) {
      Binding binding = env.getOpt(name);
      if (binding != null) {
        return binding.kind != Kind.VAL;
      }
      return parent.hasOverloaded(name);
    }

    @Override
    public @Nullable Type getTypeOpt(String name) {
      Binding binding = env.getTop(name);
      if (binding != null) {
        if (binding.kind == Kind.VAL) {
          return binding.id.type;
        }
        requireNonNull(binding.overloadId);
        return typeSystem.multi(
            transformEager(
                env.getOverloads(binding.overloadId), Core.Pat::type));
      }
      return parent.getTypeOpt(name);
    }
  }

  /** Factory that always returns a given {@link Term}. */
  static class SimpleTermFactory implements Function<TypeSystem, Term> {
    private final Term term;

    SimpleTermFactory(Term term) {
      this.term = term;
    }

    @Override
    public Term apply(TypeSystem typeSystem) {
      return term;
    }

    @Override
    public String toString() {
      return term.toString();
    }
  }

  /** Pair consisting of a term and a variable. */
  private static class TermVariable {
    final Term term;
    final Variable variable;

    private TermVariable(Term term, Variable variable) {
      this.term = term;
      this.variable = variable;
    }

    @Override
    public String toString() {
      return term + " = " + variable;
    }
  }

  /**
   * A type environment that consists of a type environment plus one binding.
   */
  private static class BindTypeEnv implements TypeEnv {
    private final String definedName;
    private final Kind kind;
    private final Function<TypeSystem, Term> termFactory;
    private final TypeEnv parent;

    BindTypeEnv(
        String definedName,
        Kind kind,
        Function<TypeSystem, Term> termFactory,
        TypeEnv parent) {
      this.definedName = requireNonNull(definedName);
      this.kind = kind;
      this.termFactory = requireNonNull(termFactory);
      this.parent = requireNonNull(parent);
    }

    @Override
    public int count(String name) {
      int count = 0;
      for (BindTypeEnv e = this; ; e = (BindTypeEnv) e.parent) {
        if (e.definedName.equals(name)) {
          ++count;
        }
        if (!(e.parent instanceof BindTypeEnv)) {
          return count + e.parent.count(name);
        }
      }
    }

    @Override
    public Term get(
        TypeSystem typeSystem,
        String name,
        Function<String, RuntimeException> exceptionFactory) {
      for (BindTypeEnv e = this; ; e = (BindTypeEnv) e.parent) {
        if (e.definedName.equals(name)) {
          return e.termFactory.apply(typeSystem);
        }
        if (!(e.parent instanceof BindTypeEnv)) {
          return e.parent.get(typeSystem, name, exceptionFactory);
        }
      }
    }

    @Override
    public @Nullable Type getTypeOpt(String name) {
      return getAncestor().getTypeOpt(name);
    }

    /**
     * Returns the nearest ancestor of this environment that is not a {@link
     * BindTypeEnv}.
     */
    private TypeEnv getAncestor() {
      BindTypeEnv e = this;
      while (e.parent instanceof BindTypeEnv) {
        e = (BindTypeEnv) e.parent;
      }
      return e.parent;
    }

    @Override
    public boolean has(String name) {
      for (BindTypeEnv e = this; ; e = (BindTypeEnv) e.parent) {
        if (e.definedName.equals(name)) {
          return true;
        }
        if (!(e.parent instanceof BindTypeEnv)) {
          return e.parent.has(name);
        }
      }
    }

    @Override
    public boolean hasOverloaded(String name) {
      for (BindTypeEnv e = this; ; e = (BindTypeEnv) e.parent) {
        // A variable is overloaded if any of its declarations are overloaded.
        // So, if this declaration matches name but is not overloaded, carry on
        // looking further up the stack.
        if (e.definedName.equals(name) && e.kind != Kind.VAL) {
          return true;
        }
        if (!(e.parent instanceof BindTypeEnv)) {
          return e.parent.hasOverloaded(name);
        }
      }
    }

    @Override
    public void collectInstances(
        TypeSystem typeSystem, String name, Consumer<Term> consumer) {
      for (BindTypeEnv e = this; ; e = (BindTypeEnv) e.parent) {
        if (e.definedName.equals(name)) {
          if (e.kind == Kind.OVER) {
            // We have reached the 'over <name>' declaration, and therefore
            // there are no more instances of the overload to see.
            return;
          }
          consumer.accept(e.termFactory.apply(typeSystem));
        }
        if (!(e.parent instanceof BindTypeEnv)) {
          // If we're at this point it's probably an error. We should have seen
          // 'over <name>'.
          e.parent.collectInstances(typeSystem, name, consumer);
          break;
        }
      }
    }

    @Override
    public String toString() {
      final Map<String, String> map = new LinkedHashMap<>();
      for (BindTypeEnv e = this; ; ) {
        map.putIfAbsent(e.definedName, e.termFactory.toString());
        if (e.parent instanceof BindTypeEnv) {
          e = (BindTypeEnv) e.parent;
        } else {
          return map.toString();
        }
      }
    }
  }

  /**
   * Contains a {@link TypeEnv} and adds to it by calling {@link
   * TypeEnv#bind(String, Kind, Function)}.
   */
  private class TypeEnvHolder implements TriConsumer<String, Kind, Type> {
    private TypeEnv typeEnv;

    TypeEnvHolder(TypeEnv typeEnv) {
      this.typeEnv = requireNonNull(typeEnv);
    }

    @Override
    public void accept(String name, Kind kind, Type type) {
      if (kind == Kind.INST && !typeEnv.hasOverloaded(name)) {
        // If we're about to push a 'val inst', push an 'over' first.
        Type overload = typeSystem.lookup(BuiltIn.Datatype.OVERLOAD);
        typeEnv = typeEnv.bind(name, Kind.OVER, typeToTerm(overload));
      }
      typeEnv = typeEnv.bind(name, kind, typeToTerm(type));
    }

    private Function<TypeSystem, Term> typeToTerm(Type type) {
      return new Function<TypeSystem, Term>() {
        @Override
        public Term apply(TypeSystem typeSystem_) {
          return TypeResolver.this.toTerm(type, Subst.EMPTY);
        }

        @Override
        public String toString() {
          return type.moniker();
        }
      };
    }

    public void bind(String name, Term term) {
      typeEnv = typeEnv.bind(name, term);
    }
  }

  /** Result of validating a declaration. */
  public static class Resolved {
    public final Environment env;
    public final Ast.Decl originalNode;
    public final Ast.Decl node;
    public final TypeMap typeMap;

    private Resolved(
        Environment env,
        Ast.Decl originalNode,
        Ast.Decl node,
        TypeMap typeMap) {
      this.env = env;
      this.originalNode = requireNonNull(originalNode);
      this.node = requireNonNull(node);
      this.typeMap = requireNonNull(typeMap);
      checkArgument(
          originalNode instanceof Ast.FunDecl
              ? node instanceof Ast.ValDecl
              : originalNode.getClass() == node.getClass());
    }

    static Resolved of(
        Environment env,
        Ast.Decl originalNode,
        Ast.Decl node,
        TypeMap typeMap) {
      return new Resolved(env, originalNode, node, typeMap);
    }

    public Ast.Exp exp() {
      if (node instanceof Ast.ValDecl) {
        final Ast.ValDecl valDecl = (Ast.ValDecl) node;
        if (valDecl.valBinds.size() == 1) {
          final Ast.ValBind valBind = valDecl.valBinds.get(0);
          return valBind.exp;
        }
      }
      throw new AssertionError("not an expression: " + node);
    }
  }

  /** Substitution. */
  private abstract static class Subst {
    static final Subst EMPTY = new EmptySubst();

    Subst plus(TypeVar typeVar, Variable variable) {
      return new PlusSubst(this, typeVar, variable);
    }

    abstract @Nullable Variable get(TypeVar typeVar);

    /**
     * The orderedness variables of the collections in one instantiation, by
     * element type, or null outside an instantiation.
     *
     * <p>A collection's orderedness is decided by its use, and the collections
     * of one instantiation are one use: {@code iterate}, of type "&alpha;
     * collection &rarr; (&alpha; collection * &alpha; collection &rarr; &alpha;
     * collection) &rarr; &alpha; collection", applied to a list returns a list.
     * Give each occurrence an orderedness of its own and nothing relates them,
     * so the argument being a list says nothing about the result, which is then
     * read back as a bag.
     */
    abstract @Nullable Map<Type, Variable> orderedness();

    /** Returns a substitution that starts an instantiation's orderedness. */
    Subst instantiating() {
      return new OrderednessSubst(this);
    }
  }

  /**
   * Substitution that starts a scope in which collections of the same element
   * type share an orderedness.
   */
  private static class OrderednessSubst extends Subst {
    final Subst parent;
    final Map<Type, Variable> orderedness = new HashMap<>();

    OrderednessSubst(Subst parent) {
      this.parent = parent;
    }

    @Override
    @Nullable
    Variable get(TypeVar typeVar) {
      return parent.get(typeVar);
    }

    @Override
    Map<Type, Variable> orderedness() {
      return orderedness;
    }

    @Override
    public String toString() {
      return parent.toString();
    }
  }

  /** Empty substitution. */
  private static class EmptySubst extends Subst {
    @Override
    public String toString() {
      return "[]";
    }

    @Override
    @Nullable
    Variable get(TypeVar typeVar) {
      return null;
    }

    @Override
    @Nullable
    Map<Type, Variable> orderedness() {
      return null;
    }
  }

  /**
   * Substitution that adds one (type, variable) assignment to a parent
   * substitution.
   */
  private static class PlusSubst extends Subst {
    final Subst parent;
    final TypeVar typeVar;
    final Variable variable;

    PlusSubst(Subst parent, TypeVar typeVar, Variable variable) {
      this.parent = parent;
      this.typeVar = typeVar;
      this.variable = variable;
    }

    @Override
    @Nullable
    Variable get(TypeVar typeVar) {
      return typeVar.equals(this.typeVar) ? variable : parent.get(typeVar);
    }

    @Override
    @Nullable
    Map<Type, Variable> orderedness() {
      return parent.orderedness();
    }

    @Override
    public String toString() {
      final Map<TypeVar, Term> map = new LinkedHashMap<>();
      for (PlusSubst e = this; ; ) {
        map.putIfAbsent(e.typeVar, e.variable);
        if (e.parent instanceof PlusSubst) {
          e = (PlusSubst) e.parent;
        } else {
          return map.toString();
        }
      }
    }
  }

  /** Error while deducing type. */
  public static class TypeException extends CompileException {
    public TypeException(String message, Pos pos) {
      super(message, false, pos);
    }
  }

  /**
   * Visitor that expands progressive types if they are used in field
   * references.
   */
  static class FieldExpander extends EnvVisitor {
    /**
     * Identifiers that refer to a variable, not to a value in {@code env}, each
     * with the environment that binds it.
     */
    private final Map<Ast.Id, BindTypeEnv> localIds;

    /** The expression of each variable that a {@code let} binds. */
    private final Map<BindTypeEnv, Ast.Exp> localExps;

    static FieldExpander create(
        TypeSystem typeSystem,
        Environment env,
        Map<Ast.Id, BindTypeEnv> localIds,
        Map<BindTypeEnv, Ast.Exp> localExps) {
      return new FieldExpander(typeSystem, env, localIds, localExps);
    }

    private FieldExpander(
        TypeSystem typeSystem,
        Environment env,
        Map<Ast.Id, BindTypeEnv> localIds,
        Map<BindTypeEnv, Ast.Exp> localExps) {
      super(typeSystem, env);
      this.localIds = localIds;
      this.localExps = localExps;
    }

    @Override
    protected EnvVisitor push(Environment env) {
      return new FieldExpander(typeSystem, env, localIds, localExps);
    }

    @Override
    protected void visit(Ast.Apply apply) {
      super.visit(apply);
      expandField(env, apply);
    }

    @Override
    protected void visit(Ast.Id id) {
      super.visit(id);
      expandField(env, id);
    }

    private @Nullable TypedValue expandField(Environment env, Ast.Exp exp) {
      switch (exp.op) {
        case APPLY:
          final Ast.Apply apply = (Ast.Apply) exp;
          if (apply.fn.op == Op.RECORD_SELECTOR) {
            final Ast.RecordSelector selector = (Ast.RecordSelector) apply.fn;
            final TypedValue typedValue = expandField(env, apply.arg);
            if (typedValue != null) {
              final Object field;
              try {
                typedValue.discoverField(typeSystem, selector.name);
                // Only a field that is itself a typed value continues the
                // walk. A connection is not one: there is nothing in it to
                // discover, and `c.prepare f` names a method of a connection,
                // not a field of one.
                field = typedValue.fieldValueAs(selector.name, Object.class);
              } catch (MorelRuntimeException e) {
                // A value discovers its fields with no idea where in the
                // program it is read; the field reference knows.
                throw e.pos().equals(Pos.ZERO) ? e.withPos(apply.pos()) : e;
              }
              return field instanceof TypedValue ? (TypedValue) field : null;
            }
          }
          return null;

        case ID:
          // In "val s = file.scott; from s in file.map.states yield
          // s.state", the "s" of "s.state" is the query's variable, not
          // the value "s" in the environment. A variable that a "let"
          // binds, such as "w" in "let val w = file.wordle in w.words end",
          // is the value of its expression.
          final @Nullable BindTypeEnv binder = localIds.get((Ast.Id) exp);
          if (binder != null) {
            final Ast.@Nullable Exp localExp = localExps.get(binder);
            return localExp == null ? null : expandField(env, localExp);
          }
          final Binding binding = env.getOpt(((Ast.Id) exp).name);
          if (binding != null && binding.value instanceof TypedValue) {
            return (TypedValue) binding.value;
          }
          // fall through

        default:
          return null;
      }
    }
  }

  /**
   * Output of the type resolution of a {@code from} step, and input to the next
   * step.
   */
  private static class Triple {
    /**
     * The environment enclosing the query. This is the environment for the
     * initial step, and also the environment in which "skip" and "limit"
     * expressions execute.
     */
    final TypeEnv root;
    /** The environment for this step. */
    final TypeEnv e;

    final Variable v;
    /** Collection (list or bag) type; null if not a collection. */
    final @Nullable Variable c;

    private Triple(TypeEnv root, TypeEnv e, Variable v, @Nullable Variable c) {
      this.root = requireNonNull(root);
      this.e = requireNonNull(e);
      this.v = requireNonNull(v);
      this.c = c;
    }

    /** Represents a singleton, not a collection. */
    static Triple singleton(TypeEnv root, TypeEnv e, Variable v) {
      return new Triple(root, e, v, null);
    }

    /**
     * Creates a triple for the output of a step, binding what the next step
     * will read: {@code current} is its row, {@code ordinal} the collection
     * whose rows it counts.
     *
     * <p>Binding them here is what attributes an occurrence to a step. An
     * expression evaluated before a query's first row is deduced in {@link
     * #root}, which no step of this query has touched, so it reads the bindings
     * the <i>enclosing</i> step left &mdash; which is the rule.
     */
    static Triple of(TypeEnv root, TypeEnv e, Variable v, Variable c) {
      return new Triple(
          root,
          e.bind(BuiltIn.Z_CURRENT.mlName, v).bind(BuiltIn.Z_ORDINAL.mlName, c),
          v,
          c);
    }

    Triple withEnv(TypeEnv e) {
      return e == this.e ? this : new Triple(root, e, v, c);
    }
  }

  /** Frame in which an "over" expression is resolved. */
  private static class AggFrame {
    final Triple p;

    /** Number of nested "over" expressions encountered. */
    int activeCount = 0;

    private AggFrame(Triple p) {
      this.p = p;
    }
  }

  /** Instance of an overloaded function. */
  private static class Inst {
    private final String name;
    private final Variable vFn;
    private final Variable vArg;
    private final Variable vResult;

    Inst(String name, Variable vFn, Variable vArg, Variable vResult) {
      this.name = name;
      this.vFn = vFn;
      this.vArg = vArg;
      this.vResult = vResult;
    }

    @Override
    public String toString() {
      return format("overload '%s' %s = %s -> %s", name, vFn, vArg, vResult);
    }
  }

  /**
   * The shape of a scan's source, which determines the query's collection type.
   */
  private enum SourceKind {
    /**
     * No source expression (e.g. {@code from p}, iterating all values of a
     * type); the query inherits the input's orderedness, as {@link #SCALAR}
     * does.
     */
    NONE,
    /**
     * A scalar equality (e.g. {@code from i = x}); the query inherits the
     * input's orderedness.
     */
    SCALAR,
    /**
     * A collection (e.g. {@code from i in e}); the query matches the source
     * (first scan) or melds with the input (join).
     */
    COLLECTION
  }

  private static class PatTerm {
    final Ast.IdPat id;
    final Term term;
    final UnaryOperator<Term> accessor;

    private PatTerm(Ast.IdPat id, Term term, UnaryOperator<Term> accessor) {
      this.id = requireNonNull(id);
      this.term = requireNonNull(term);
      this.accessor = requireNonNull(accessor);
    }

    @Override
    public String toString() {
      return format("id %s term %s", id, term);
    }
  }

  /** One operand of a record with modifiers, as deduced. */
  private static class Operand {
    /** The deduced form of the operand. */
    final Ast.Exp exp;

    /** The variable the operand's type was deduced into. */
    final Variable variable;

    /** The operand's field names, or null if its type is not a known record. */
    final @Nullable List<String> names;

    /** The conditions the operand's type carries; empty if unknown. */
    final List<Ast.Fn> checks;

    Operand(
        Ast.Exp exp,
        Variable variable,
        @Nullable List<String> names,
        List<Ast.Fn> checks) {
      this.exp = exp;
      this.variable = variable;
      this.names = names;
      this.checks = checks;
    }

    /**
     * Returns a copy whose field names, and the conditions that come with them,
     * are now known.
     */
    Operand withFields(List<String> names, List<Ast.Fn> checks) {
      return new Operand(exp, variable, names, checks);
    }
  }

  /**
   * The operands of a record with modifiers -- its base, and the argument of
   * each of its {@code all} modifiers -- as deduced by {@link #deduceOperands}.
   *
   * <p>Keyed by identity, because two operands may be equal expressions and
   * still be distinct nodes. That is also why the map is not an {@code
   * ImmutableMap}, which would hash such operands together.
   *
   * <p>Immutable. {@link #deduceOperands} fills the map and hands it over;
   * every caller only reads.
   */
  private static class OperandMap {
    private final Map<Ast.Exp, Operand> operands;

    OperandMap(Map<Ast.Exp, Operand> operands) {
      this.operands = unmodifiableMap(operands);
    }

    /** Returns whether every operand's field names are known. */
    boolean isComplete() {
      return operands.values().stream().allMatch(o -> o.names != null);
    }

    private Operand operand(Ast.Exp exp) {
      return requireNonNull(operands.get(exp), "operand");
    }

    Ast.Exp exp(Ast.Exp exp) {
      return operand(exp).exp;
    }

    Variable variable(Ast.Exp exp) {
      return operand(exp).variable;
    }

    List<String> fieldNames(Ast.Exp exp) {
      return requireNonNull(operand(exp).names, "field names");
    }

    List<Ast.Fn> checks(Ast.Exp exp) {
      return operand(exp).checks;
    }
  }
}

// End TypeResolver.java
