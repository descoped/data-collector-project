package io.descoped.dc.core.el;

import org.apache.commons.jexl3.JexlExpression;
import org.apache.commons.jexl3.JexlScript;
import org.apache.commons.jexl3.internal.Debugger;
import org.apache.commons.jexl3.parser.ASTArrayAccess;
import org.apache.commons.jexl3.parser.ASTIdentifier;
import org.apache.commons.jexl3.parser.ASTIdentifierAccess;
import org.apache.commons.jexl3.parser.ASTMethodNode;
import org.apache.commons.jexl3.parser.ASTNullpNode;
import org.apache.commons.jexl3.parser.ASTReference;
import org.apache.commons.jexl3.parser.ASTTernaryNode;
import org.apache.commons.jexl3.parser.JexlNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The variables an expression reads, as the sandbox's JEXL engine reads them: the names whose evaluation fails when
 * the variable is not set. JEXL gives every name an expression names ({@link JexlScript#getVariables()}); a name is
 * left out when no place of it fails while it is not set, as JEXL 3.7 decides it in strict mode with safe navigation
 * (the sandbox's engine):
 * <ul>
 *   <li>the condition of a ternary ({@code x ? a : b}, {@code x ?: b}) and the left side of {@code ??}, and a
 *       reference or an element of it there ({@code x.y ?? a}): JEXL's {@code isTernaryProtected};</li>
 *   <li>a name followed by a property or a method ({@code x.y}, {@code x.length()}): safe navigation gives
 *       {@code null}, unless an element is taken after it ({@code x[0]}, {@code x.y[0]}).</li>
 * </ul>
 * Every other place fails: {@code empty(x)}, {@code x == null}, {@code size(x)}, a branch of a ternary. A branch that
 * a run does not take, and the right side of {@code &&} and {@code ||} that a run does not evaluate, are read too:
 * the check cannot know which a run takes. The rules are JEXL's own, walked on the parsed tree; the tests of the
 * package hold them against the engine.
 */
final class VariableReads {

    private VariableReads() {
    }

    /**
     * The variables a parsed expression reads.
     *
     * @param parsed the expression, as the sandbox's engine parsed it, or {@code null}
     * @return the names, in the order JEXL gives them; empty for {@code null}
     */
    static Set<String> of(JexlExpression parsed) {
        if (!(parsed instanceof JexlScript script)) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        script.getVariables().forEach(path -> names.add(path.getFirst()));
        Identifiers identifiers = new Identifiers();
        identifiers.debug(parsed);
        Set<String> reads = new LinkedHashSet<>();
        for (String name : names) {
            List<ASTIdentifier> places = identifiers.found.stream()
                    .filter(identifier -> name.equals(identifier.getName())).toList();
            if (places.isEmpty() || places.stream().anyMatch(VariableReads::failsWhenUnset)) {
                reads.add(name);
            }
        }
        return Collections.unmodifiableSet(reads);
    }

    /**
     * The keys of a bound object an expression reads by name: {@code ENV.folder}, {@code ENV.'folder'} and
     * {@code ENV['folder']} read {@code folder}. A read whose key the text does not name ({@code ENV[name]}, a method
     * of the object, the object itself) is told as {@code null} among the keys.
     *
     * @param parsed the expression, as the sandbox's engine parsed it, or {@code null}
     * @param object the name of the bound object
     * @return the keys, in the order JEXL gives them, with {@code null} for a read of any key; empty when it reads none
     */
    static Set<String> keys(JexlExpression parsed, String object) {
        if (!(parsed instanceof JexlScript script)) {
            return Collections.emptySet();
        }
        Set<String> keys = new LinkedHashSet<>();
        script.getVariables().stream().filter(path -> object.equals(path.getFirst()))
                .forEach(path -> keys.add(path.size() > 1 ? path.get(1) : null));
        return Collections.unmodifiableSet(keys);
    }

    // whether the evaluation of a variable's place fails when the variable is not set
    private static boolean failsWhenUnset(ASTIdentifier identifier) {
        JexlNode parent = identifier.jjtGetParent();
        if (parent instanceof ASTReference reference && reference.jjtGetChild(0) == identifier) {
            return referenceFails(reference) && !isTernaryProtected(reference);
        }
        return !isTernaryProtected(identifier);
    }

    // a reference whose first name is not set: JEXL's visit of ASTReference, with every value null; with safe
    // navigation, a property or a method after the name gives null, and an element taken after it fails
    private static boolean referenceFails(ASTReference reference) {
        int children = reference.jjtGetNumChildren();
        boolean antish = !(reference.jjtGetParent() instanceof ASTReference);
        boolean named = false;
        JexlNode property = null;
        for (int c = 0; c < children; c++) {
            JexlNode child = reference.jjtGetChild(c);
            if (child instanceof ASTMethodNode) {
                if (named && child.jjtGetChild(0) instanceof ASTIdentifierAccess) {
                    property = child;
                }
                antish = false;
                break;
            }
            if (child instanceof ASTArrayAccess) {
                property = child;
                antish = false;
                break;
            }
            if (antish) {
                if (c == 0) {
                    named = true;
                    continue;
                }
                if (!(child instanceof ASTIdentifierAccess access)) {
                    property = child;
                    break;
                }
                if (access.isSafe() || access.isExpression()) {
                    break;
                }
            } else if (c != children - 1) {
                property = c == 0 && children > 1 ? reference.jjtGetChild(1) : child;
                break;
            }
        }
        if (property != null) {
            return !property.isSafeLhs(true);
        }
        return antish && !reference.isSafeLhs(true);
    }

    // JEXL's isTernaryProtected: the condition of a ternary and the left side of ?? do not fail on a name not set
    private static boolean isTernaryProtected(JexlNode start) {
        JexlNode node = start;
        for (JexlNode walk = node.jjtGetParent(); walk != null; walk = walk.jjtGetParent()) {
            if (walk instanceof ASTTernaryNode || walk instanceof ASTNullpNode) {
                return node == walk.jjtGetChild(0);
            }
            if (!(walk instanceof ASTReference || walk instanceof ASTArrayAccess)) {
                break;
            }
            node = walk;
        }
        return false;
    }

    // the names of the context an expression names, found by walking its tree as JEXL's debugger prints it: a local
    // name (a lambda's parameter) and a name in a namespace are not variables of the context
    private static final class Identifiers extends Debugger {
        private final List<ASTIdentifier> found = new ArrayList<>();

        @Override
        protected Object visit(ASTIdentifier node, Object data) {
            if (node.getSymbol() < 0 && node.getNamespace() == null) {
                found.add(node);
            }
            return super.visit(node, data);
        }
    }
}
