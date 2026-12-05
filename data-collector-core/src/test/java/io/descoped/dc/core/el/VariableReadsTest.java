package io.descoped.dc.core.el;

import org.apache.commons.jexl3.JexlException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The variables an expression reads, as the check of the variables sees them (VariableReads), held against the
 * sandbox's engine itself: for each shape, the evaluation in a scope where x is not set (and y is "abc") fails on x
 * exactly when the check counts x as read. A shape the engine evaluates without failing on x is never a finding of
 * the check; a shape it fails on always is.
 *
 * The null-guarded reads: x ?? 'a' passes (the left of ?? is protected), and empty(x) and x == null fail, as does
 * every other place of x that is not the condition of a ternary or the left of ??, or a name a property or a method
 * follows (safe navigation gives null).
 */
class VariableReadsTest {

    static final Map<String, Object> Y_ONLY = Map.of("y", "abc");

    // whether the evaluation fails because x is not set
    static boolean engineFailsOnX(String expression) {
        try {
            ExpressionCompiler.value("${" + expression + "}").value(Scopes.of(Y_ONLY));
            return false;
        } catch (JexlException.Variable e) {
            // x, or a name JEXL reads as a dotted name (x.y) since x is not set
            return "x".equals(e.getVariable()) || e.getVariable().startsWith("x.");
        } catch (RuntimeException e) {
            // a failure that is not about x (a null operand, a null property)
            return false;
        }
    }

    static boolean checkReadsX(String expression) {
        return ExpressionCompiler.value("${" + expression + "}").variables().contains("x");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            # expression          | x is read: the engine fails on it when it is not set
            x ?? 'a'              | false
            empty(x)              | true
            x == null             | true
            x                     | true
            x === null            | true
            size(x)               | true
            !x                    | true
            x && true             | true
            x ? 1 : 2             | false
            x ?: 'b'              | false
            (x ?? 1) + 2          | false
            y + (x ?? '')         | false
            x.y ?? 1              | false
            x?.y ?? 1             | false
            x.y ? 1 : 2           | false
            x ?? x                | true
            x != null ? x : 1     | true
            empty(x) ? 1 : x      | true
            true ? x : 1          | true
            x.y                   | false
            x?.y                  | false
            x.y.z                 | false
            x.length()            | false
            x.y.length()          | false
            x.y == null           | false
            x[0]                  | true
            x['y']                | true
            x.y[0]                | true
            (x).y                 | true
            {'k': x}.k            | true
            [x, y]                | true
            'a' =~ x              | true
            cast.toLong(x)        | true
            x[0] ?? 1             | false
            (x) ?? 1              | true
            """)
    void thatTheCheckReadsWhatTheEngineFailsOn(String expression, boolean read) {
        assertEquals(read, engineFailsOnX(expression), "the engine");
        assertEquals(read, checkReadsX(expression), "the check");
    }

    // a branch of a ternary that a run does not take is read all the same: the check cannot know which a run takes
    @Test
    void thatABranchARunDoesNotTakeIsRead() {
        assertEquals(false, engineFailsOnX("false ? x : 1"));
        assertEquals(true, checkReadsX("false ? x : 1"));
        assertEquals(false, engineFailsOnX("false && x"));
        assertEquals(true, checkReadsX("false && x"));
    }

    // every name an expression reads, in order; a bound object that a method or a property follows is not read, as
    // a name not set there gives null
    @Test
    void thatEveryNameIsGivenInTheOrderOfTheText() {
        assertEquals(List.of("a", "b", "c"),
                List.copyOf(ExpressionCompiler.value("${a + cast.toLong(b) + ENV.k + c}").variables()));
        assertEquals(Set.of("a", "c"), ExpressionCompiler.template("${a}-${b ?? c}-${d ?: 1}").variables());
    }

    // a lambda's parameter is not a variable of the run
    @Test
    void thatALambdaParameterIsNotRead() {
        assertEquals(Set.of("y"), ExpressionCompiler.value("${((p) -> p + y)(1)}").variables());
    }

    @Test
    void thatTheBoundNamesAreTheSandboxs() {
        assertEquals(List.of("ENV", "cast", "convert", "contentStream"), List.copyOf(ExpressionScope.boundNames(true)));
        assertEquals(List.of("cast", "convert", "contentStream"), List.copyOf(ExpressionScope.boundNames(false)));
    }
}
