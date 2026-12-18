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
package net.hydromatic.morel.ast;

import static java.lang.String.format;
import static net.hydromatic.morel.ast.AstBuilder.ast;
import static net.hydromatic.morel.parse.Parsers.appendId;
import static net.hydromatic.morel.parse.Parsers.charToString;
import static net.hydromatic.morel.parse.Parsers.stringToString;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Produces a parenthesized S-expression dump of an {@link AstNode}.
 *
 * <p>The output is intended to make tree structure (operator precedence,
 * attribute attachment, declaration shape) easily assertable from {@code .smli}
 * scripts via {@code Sys.parseTree}. It is not intended to be re-parsable; use
 * {@link AstNode#unparse} for that.
 *
 * <p>Each node is rendered as {@code (kind child1 child2 ...)}, where {@code
 * kind} is the name of the node's {@link Op} in camel case ({@code INT_LITERAL}
 * is {@code intLiteral}, {@code CONS_PAT} is {@code consPat}). Every child is
 * itself rendered as a node, except for names ({@code (id x)}, {@code
 * (namedType list (namedType int))}), the values of literals, and the labels of
 * records. A name or label that is not a plain identifier is in back-ticks, and
 * a string or character is written as a literal, with escapes, so that a dump
 * is one line. A node is never rendered as its source text; a kind of node that
 * the dumper does not know is an error.
 */
public class AstDumper {
  private AstDumper() {}

  /** Returns an S-expression dump of {@code node}. */
  public static String dump(AstNode node) {
    final StringBuilder b = new StringBuilder();
    new AstDumper().dump(b, node);
    return b.toString();
  }

  /**
   * Returns the kind of a node: the name of its {@link Op} in camel case.
   *
   * <p>A {@link Ast.TypeBind} and a {@link Ast.DatatypeBind} have the {@link
   * Op} of the declaration that contains them, so their kinds are given here.
   */
  private static String kind(AstNode node) {
    if (node instanceof Ast.TypeBind) {
      return "typeBind";
    }
    if (node instanceof Ast.DatatypeBind) {
      return "datatypeBind";
    }
    return kind(node.op);
  }

  /** Returns the name of an {@link Op} in camel case, e.g. "intLiteral". */
  static String kind(Op op) {
    return kind(op.name());
  }

  /** Writes {@code node}, preceded by a space. */
  private void arg(StringBuilder b, @Nullable Object node) {
    if (node != null) {
      b.append(' ');
      dump(b, node);
    }
  }

  /** Writes each of {@code nodes}, each preceded by a space. */
  private void args(StringBuilder b, List<?> nodes) {
    for (Object node : nodes) {
      arg(b, node);
    }
  }

  private void dump(StringBuilder b, Object node) {
    if (node instanceof AstNode) {
      b.append('(').append(kind((AstNode) node));
      body(b, (AstNode) node);
      b.append(')');
    } else if (node instanceof Ast.RangeListItem) {
      final Ast.RangeListItem item = (Ast.RangeListItem) node;
      b.append("(rangeListItem ").append(kind(item.kind.name()));
      arg(b, item.lo);
      arg(b, item.hi);
      b.append(')');
    } else {
      throw new IllegalArgumentException(format("cannot dump %s", node));
    }
  }

  /** Converts an upper-case name, such as "AT_LEAST", to camel case. */
  private static String kind(String name) {
    final String[] words = name.toLowerCase(Locale.ROOT).split("_");
    final StringBuilder b = new StringBuilder(words[0]);
    for (int i = 1; i < words.length; i++) {
      b.append(Character.toUpperCase(words[i].charAt(0)))
          .append(words[i].substring(1));
    }
    return b.toString();
  }

  /** Writes what follows the kind of {@code node}: its children. */
  private void body(StringBuilder b, AstNode node) {
    if (bodyLeaf(b, node)
        || bodyExp(b, node)
        || bodyQuery(b, node)
        || bodyPat(b, node)
        || bodyType(b, node)
        || bodyDecl(b, node)) {
      return;
    }
    throw new IllegalArgumentException(
        format("cannot dump %s: %s", node.getClass().getSimpleName(), node));
  }

  private boolean bodyLeaf(StringBuilder b, AstNode node) {
    if (node instanceof Ast.Literal) {
      literal(b, (Ast.Literal) node, ((Ast.Literal) node).value);
    } else if (node instanceof Ast.LiteralPat) {
      literal(b, node, ((Ast.LiteralPat) node).value);
    } else if (node instanceof Ast.Id) {
      name(b, ((Ast.Id) node).name);
    } else if (node instanceof Ast.IdPat) {
      name(b, ((Ast.IdPat) node).name);
    } else if (node instanceof Ast.TyVar) {
      b.append(' ').append(((Ast.TyVar) node).name);
    } else if (node instanceof Ast.OpSection) {
      name(b, ((Ast.OpSection) node).name);
    } else if (node instanceof Ast.RecordSelector) {
      final Ast.RecordSelector s = (Ast.RecordSelector) node;
      name(b, s.name);
      if (s.safe) {
        b.append(" safe");
      }
    } else if (node instanceof Ast.WildcardPat
        || node instanceof Ast.Current
        || node instanceof Ast.Elements
        || node instanceof Ast.Ordinal
        || node instanceof Ast.Distinct
        || node instanceof Ast.Unorder) {
      // no children
    } else {
      return false;
    }
    return true;
  }

  private boolean bodyExp(StringBuilder b, AstNode node) {
    if (node instanceof Ast.InfixCall) {
      arg(b, ((Ast.InfixCall) node).a0);
      arg(b, ((Ast.InfixCall) node).a1);
    } else if (node instanceof Ast.PrefixCall) {
      arg(b, ((Ast.PrefixCall) node).a);
    } else if (node instanceof Ast.Apply) {
      arg(b, ((Ast.Apply) node).fn);
      arg(b, ((Ast.Apply) node).arg);
    } else if (node instanceof Ast.PostfixApp) {
      final Ast.PostfixApp p = (Ast.PostfixApp) node;
      arg(b, p.receiver);
      name(b, p.methodName);
      arg(b, p.arg);
    } else if (node instanceof Ast.Aggregate) {
      arg(b, ((Ast.Aggregate) node).aggregate);
      arg(b, ((Ast.Aggregate) node).argument);
    } else if (node instanceof Ast.AnnotatedExp) {
      arg(b, ((Ast.AnnotatedExp) node).exp);
      arg(b, ((Ast.AnnotatedExp) node).type);
    } else if (node instanceof Ast.Cast) {
      arg(b, ((Ast.Cast) node).exp);
      arg(b, ((Ast.Cast) node).type);
    } else if (node instanceof Ast.CheckExp) {
      arg(b, ((Ast.CheckExp) node).exp);
      args(b, ((Ast.CheckExp) node).checks);
    } else if (node instanceof Ast.Tuple) {
      args(b, ((Ast.Tuple) node).args);
    } else if (node instanceof Ast.ListExp) {
      args(b, ((Ast.ListExp) node).args);
    } else if (node instanceof Ast.RangeList) {
      args(b, ((Ast.RangeList) node).items);
    } else if (node instanceof Ast.Record) {
      record(b, (Ast.Record) node);
    } else if (node instanceof Ast.If) {
      final Ast.If i = (Ast.If) node;
      arg(b, i.condition);
      arg(b, i.ifTrue);
      arg(b, i.ifFalse);
    } else if (node instanceof Ast.Raise) {
      arg(b, ((Ast.Raise) node).exp);
    } else if (node instanceof Ast.TypeString) {
      arg(b, ((Ast.TypeString) node).exp);
    } else if (node instanceof Ast.AttributedExp) {
      arg(b, ((Ast.AttributedExp) node).exp);
      args(b, ((Ast.AttributedExp) node).attributes);
    } else if (node instanceof Ast.Attribute) {
      attribute(b, (Ast.Attribute) node);
    } else if (node instanceof Ast.Let) {
      args(b, ((Ast.Let) node).decls);
      arg(b, ((Ast.Let) node).exp);
    } else if (node instanceof Ast.Fn) {
      args(b, ((Ast.Fn) node).matchList);
    } else if (node instanceof Ast.Match) {
      arg(b, ((Ast.Match) node).pat);
      arg(b, ((Ast.Match) node).exp);
    } else if (node instanceof Ast.Case) {
      arg(b, ((Ast.Case) node).exp);
      args(b, ((Ast.Case) node).matchList);
    } else {
      return false;
    }
    return true;
  }

  private boolean bodyQuery(StringBuilder b, AstNode node) {
    if (node instanceof Ast.Query) {
      args(b, ((Ast.Query) node).steps);
    } else if (node instanceof Ast.Scan) {
      final Ast.Scan s = (Ast.Scan) node;
      arg(b, s.pat);
      arg(b, s.exp);
      arg(b, s.condition);
    } else if (node instanceof Ast.Where) {
      arg(b, ((Ast.Where) node).exp);
    } else if (node instanceof Ast.Require) {
      arg(b, ((Ast.Require) node).exp);
    } else if (node instanceof Ast.Skip) {
      arg(b, ((Ast.Skip) node).exp);
    } else if (node instanceof Ast.Take) {
      arg(b, ((Ast.Take) node).exp);
    } else if (node instanceof Ast.Order) {
      arg(b, ((Ast.Order) node).exp);
    } else if (node instanceof Ast.Into) {
      arg(b, ((Ast.Into) node).exp);
    } else if (node instanceof Ast.Through) {
      arg(b, ((Ast.Through) node).pat);
      arg(b, ((Ast.Through) node).exp);
    } else if (node instanceof Ast.Yield) {
      arg(b, ((Ast.Yield) node).binder);
      arg(b, ((Ast.Yield) node).exp);
    } else if (node instanceof Ast.YieldAll) {
      arg(b, ((Ast.YieldAll) node).binder);
      arg(b, ((Ast.YieldAll) node).exp);
    } else if (node instanceof Ast.SetStep) {
      final Ast.SetStep s = (Ast.SetStep) node;
      if (s.distinct) {
        b.append(" distinct");
      }
      args(b, s.args);
    } else if (node instanceof Ast.Compute) {
      arg(b, ((Ast.Compute) node).aggregate);
    } else if (node instanceof Ast.Group) {
      final Ast.Group g = (Ast.Group) node;
      arg(b, g.binder);
      arg(b, g.group);
      arg(b, g.aggregate);
    } else {
      return false;
    }
    return true;
  }

  private boolean bodyPat(StringBuilder b, AstNode node) {
    if (node instanceof Ast.InfixPat) {
      arg(b, ((Ast.InfixPat) node).p0);
      arg(b, ((Ast.InfixPat) node).p1);
    } else if (node instanceof Ast.ConPat) {
      arg(b, ((Ast.ConPat) node).tyCon);
      arg(b, ((Ast.ConPat) node).pat);
    } else if (node instanceof Ast.Con0Pat) {
      arg(b, ((Ast.Con0Pat) node).tyCon);
    } else if (node instanceof Ast.AsPat) {
      arg(b, ((Ast.AsPat) node).id);
      arg(b, ((Ast.AsPat) node).pat);
    } else if (node instanceof Ast.TuplePat) {
      args(b, ((Ast.TuplePat) node).args);
    } else if (node instanceof Ast.ListPat) {
      args(b, ((Ast.ListPat) node).args);
    } else if (node instanceof Ast.RecordPat) {
      final Ast.RecordPat r = (Ast.RecordPat) node;
      r.args.forEach((label, pat) -> labeled(b, label, pat));
      if (r.ellipsis) {
        b.append(" ...");
      }
    } else if (node instanceof Ast.AnnotatedPat) {
      arg(b, ((Ast.AnnotatedPat) node).pat);
      arg(b, ((Ast.AnnotatedPat) node).type);
    } else {
      return false;
    }
    return true;
  }

  private boolean bodyType(StringBuilder b, AstNode node) {
    if (node instanceof Ast.NamedType) {
      name(b, ((Ast.NamedType) node).name);
      args(b, ((Ast.NamedType) node).types);
    } else if (node instanceof Ast.TupleType) {
      args(b, ((Ast.TupleType) node).types);
    } else if (node instanceof Ast.CompositeType) {
      args(b, ((Ast.CompositeType) node).types);
    } else if (node instanceof Ast.FunctionType) {
      arg(b, ((Ast.FunctionType) node).paramType);
      arg(b, ((Ast.FunctionType) node).resultType);
    } else if (node instanceof Ast.RecordType) {
      for (Map.Entry<String, Ast.Type> e :
          ((Ast.RecordType) node).fieldTypes.entrySet()) {
        labeled(b, e.getKey(), e.getValue());
      }
    } else if (node instanceof Ast.ExpressionType) {
      arg(b, ((Ast.ExpressionType) node).exp);
    } else if (node instanceof Ast.CheckedType) {
      arg(b, ((Ast.CheckedType) node).type);
      args(b, ((Ast.CheckedType) node).checks);
    } else if (node instanceof Ast.AttributedType) {
      arg(b, ((Ast.AttributedType) node).type);
      args(b, ((Ast.AttributedType) node).attributes);
    } else {
      return false;
    }
    return true;
  }

  private boolean bodyDecl(StringBuilder b, AstNode node) {
    if (node instanceof Ast.ValDecl) {
      args(b, ((Ast.ValDecl) node).valBinds);
    } else if (node instanceof Ast.ValBind) {
      arg(b, ((Ast.ValBind) node).pat);
      arg(b, ((Ast.ValBind) node).exp);
    } else if (node instanceof Ast.FunDecl) {
      args(b, ((Ast.FunDecl) node).funBinds);
    } else if (node instanceof Ast.FunBind) {
      args(b, ((Ast.FunBind) node).matchList);
    } else if (node instanceof Ast.FunMatch) {
      final Ast.FunMatch m = (Ast.FunMatch) node;
      name(b, m.name);
      args(b, m.patList);
      arg(b, m.returnType);
      arg(b, m.exp);
    } else if (node instanceof Ast.OverDecl) {
      arg(b, ((Ast.OverDecl) node).pat);
    } else if (node instanceof Ast.TypeDecl) {
      args(b, ((Ast.TypeDecl) node).binds);
    } else if (node instanceof Ast.TypeBind) {
      final Ast.TypeBind t = (Ast.TypeBind) node;
      args(b, t.tyVars);
      arg(b, t.name);
      arg(b, t.type);
      args(b, t.checks);
    } else if (node instanceof Ast.DatatypeDecl) {
      args(b, ((Ast.DatatypeDecl) node).binds);
    } else if (node instanceof Ast.DatatypeBind) {
      final Ast.DatatypeBind d = (Ast.DatatypeBind) node;
      args(b, d.tyVars);
      arg(b, d.name);
      args(b, d.tyCons);
    } else if (node instanceof Ast.TyCon) {
      arg(b, ((Ast.TyCon) node).id);
      arg(b, ((Ast.TyCon) node).type);
    } else if (node instanceof Ast.AttributedDecl) {
      arg(b, ((Ast.AttributedDecl) node).decl);
      args(b, ((Ast.AttributedDecl) node).attributes);
    } else if (node instanceof Ast.FloatingAttrDecl) {
      arg(b, ((Ast.FloatingAttrDecl) node).attribute);
    } else {
      return bodySpec(b, node);
    }
    return true;
  }

  private boolean bodySpec(StringBuilder b, AstNode node) {
    if (node instanceof Ast.SignatureDecl) {
      args(b, ((Ast.SignatureDecl) node).binds);
    } else if (node instanceof Ast.SignatureBind) {
      arg(b, ((Ast.SignatureBind) node).name);
      args(b, ((Ast.SignatureBind) node).specs);
    } else if (node instanceof Ast.ValSpec) {
      arg(b, ((Ast.ValSpec) node).name);
      arg(b, ((Ast.ValSpec) node).type);
    } else if (node instanceof Ast.TypeSpec) {
      final Ast.TypeSpec t = (Ast.TypeSpec) node;
      args(b, t.tyVars);
      arg(b, t.name);
      arg(b, t.type);
    } else if (node instanceof Ast.DatatypeSpec) {
      final Ast.DatatypeSpec d = (Ast.DatatypeSpec) node;
      args(b, d.tyVars);
      arg(b, d.name);
      args(b, d.tyCons);
    } else if (node instanceof Ast.ExceptionSpec) {
      arg(b, ((Ast.ExceptionSpec) node).name);
      arg(b, ((Ast.ExceptionSpec) node).type);
    } else if (node instanceof Ast.AttributedSpec) {
      arg(b, ((Ast.AttributedSpec) node).spec);
      args(b, ((Ast.AttributedSpec) node).attributes);
    } else if (node instanceof Ast.FloatingAttrSpec) {
      arg(b, ((Ast.FloatingAttrSpec) node).attribute);
    } else {
      return false;
    }
    return true;
  }

  /**
   * Writes a name, preceded by a space, in back-ticks if it is not a plain
   * identifier.
   */
  private static void name(StringBuilder b, String name) {
    b.append(' ');
    appendId(b, name);
  }

  /** Writes " (label node)". */
  private void labeled(StringBuilder b, String label, Object node) {
    b.append(" (");
    appendId(b, label);
    arg(b, node);
    b.append(')');
  }

  private void record(StringBuilder b, Ast.Record r) {
    arg(b, r.base);
    r.args.forEach(
        (id, exp) -> {
          // A field written "{x}" has no label of its own; it is "x".
          final String label =
              id.name.isEmpty() ? ast.implicitLabelOpt(exp) : id.name;
          labeled(b, label == null ? "_" : label, exp);
        });
    r.modifiers.forEach(modifier -> modifier(b, modifier));
  }

  private void modifier(StringBuilder b, Ast.Modifier modifier) {
    // All of the modifier's keywords, not the first: "extend" and
    // "extend or skip" are different modifiers, and so are "replace"
    // and "replace lenient all".
    b.append(" (").append(kind(modifier.op)).append(' ');
    b.append(modifier.verbs());
    if (modifier instanceof Ast.AssignModifier) {
      ((Ast.AssignModifier) modifier)
          .args.forEach((id, exp) -> labeled(b, id.name, exp));
    } else if (modifier instanceof Ast.RemoveModifier) {
      ((Ast.RemoveModifier) modifier)
          .labels.forEach(label -> name(b, label.name));
    } else if (modifier instanceof Ast.RenameModifier) {
      ((Ast.RenameModifier) modifier)
          .args.forEach(
              (to, from) -> {
                b.append(" (");
                appendId(b, to.name);
                name(b, from.name);
                b.append(')');
              });
    } else {
      modifier.forEachExp(exp -> arg(b, exp));
    }
    b.append(')');
  }

  private void attribute(StringBuilder b, Ast.Attribute a) {
    final String marker;
    switch (a.kind) {
      case EXP:
        marker = "@";
        break;
      case DECL:
        marker = "@@";
        break;
      case FLOATING:
      default:
        marker = "@@@";
        break;
    }
    b.append(' ').append(marker).append(a.name);
    arg(b, a.payload);
    arg(b, a.typePayload);
  }

  private static void literal(StringBuilder b, AstNode node, Object v) {
    if (node.op == Op.CHAR_LITERAL || node.op == Op.CHAR_LITERAL_PAT) {
      // The value of a character literal is a string if the literal is not
      // valid, such as "#"ab"", which is an error only later.
      final String s =
          v instanceof Character
              ? charToString((Character) v)
              : stringToString(v.toString());
      b.append(" #\"").append(s).append('"');
    } else if (v instanceof String) {
      b.append(" \"").append(stringToString((String) v)).append('"');
    } else if (node.op == Op.UNIT_LITERAL) {
      // no value
    } else {
      // A number is written as it was written in the source, not as its
      // value prints: Morel writes a negative literal "~1", where the
      // value gives "-1", and "1e~2" is a literal in its own right,
      // where the value gives "0.01". Fall back to the value, written
      // as Morel writes it, for a literal that has no source text, such
      // as the one that the parser makes of "~86400".
      final String text = node.pos.text();
      b.append(' ')
          .append(text != null ? text : v.toString().replace('-', '~'));
    }
  }
}

// End AstDumper.java
