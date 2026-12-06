package edu.regis.merc.model;

import edu.regis.merc.err.MuParseException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

public class MuParserTest {

    // Covers the seeded Z function, whose right hand side is "0".
    @Test
    void digitsBecomeANumberNode() throws MuParseException {
        MuExpression zero = new MuParser().parse("0");
        MuExpression many = new MuParser().parse("42");

        assertEquals(Kind.NUMBER, zero.getKind());
        assertEquals("0", zero.toString());
        assertEquals("42", many.toString());
    }

    // Covers the seeded P function, whose right hand side is "x2".
    @Test
    void variableNameKeepsItsDigits() throws MuParseException {
        MuExpression expr = new MuParser().parse("x2");

        assertEquals(Kind.VARIABLE, expr.getKind());
        assertEquals("x2", expr.toString());
    }

    // Covers the seeded add function, whose right hand side is "(x + y)".
    @Test
    void infixOperationParsesIntoAnOperationNode() throws MuParseException {
        MuExpression expr = new MuParser().parse("(x + y)");

        assertEquals(Kind.OPERATION, expr.getKind());
        assertEquals(OpKind.ADD, expr.getOpKind());
        assertEquals("(x + y)", expr.toString());
    }

    @Test
    void applicationParsesNestedCalls() throws MuParseException {
        MuExpression expr = new MuParser().parse("S(Z(0))");

        assertEquals(Kind.APPLICATION, expr.getKind());
        assertEquals("S(Z(0))", expr.toString());
    }

    @Test
    void applicationParsesItsArgumentList() throws MuParseException {
        MuExpression expr = new MuParser().parse("P(x1, x2, x3)");

        assertEquals(Kind.APPLICATION, expr.getKind());
        assertEquals("P(x1, x2, x3)", expr.toString());
    }

    @Test
    void operationNestsInsideAnApplication() throws MuParseException {
        MuExpression expr = new MuParser().parse("S((x + y))");

        assertEquals("S((x + y))", expr.toString());
    }

    @Test
    void surroundingWhitespaceIsIgnored() throws MuParseException {
        assertEquals("0", new MuParser().parse(" 0 ").toString());
        assertEquals("(x + y)", new MuParser().parse("  (x  +  y)  ").toString());
        assertEquals("P(x1, x2, x3)", new MuParser().parse("P( x1 , x2 , x3 )").toString());
    }

    @Test
    void trailingInputIsRejected() {
        assertThrows(MuParseException.class, () -> new MuParser().parse("x y"));
    }

    @Test
    void unterminatedArgumentListIsRejected() {
        assertThrows(MuParseException.class, () -> new MuParser().parse("S(Z(0)"));
    }

    @Test
    void emptyArgumentListIsRejected() {
        assertThrows(MuParseException.class, () -> new MuParser().parse("f()"));
    }

    @Test
    void operationNeedsAnOperator() {
        assertThrows(MuParseException.class, () -> new MuParser().parse("(x)"));
    }

    @Test
    void unknownCharacterIsRejected() {
        assertThrows(MuParseException.class, () -> new MuParser().parse("+"));
    }

    @Test
    void nameCannotStartWithADigit() {
        assertThrows(MuParseException.class, () -> new MuParser().parse("2x"));
    }

    @Test
    void nameMayContainUnderscores() throws MuParseException {
        assertEquals("add_one(x_1)", new MuParser().parse("add_one(x_1)").toString());
        assertThrows(MuParseException.class, () -> new MuParser().parse("_x"));
    }

    @Test
    void nullAndEmptyAreRejected() {
        assertThrows(MuParseException.class, () -> new MuParser().parse(null));
        assertThrows(MuParseException.class, () -> new MuParser().parse(""));
    }

    // Covers the seeded P function, whose left hand side is "P(x1, x2, x3)".
    @Test
    void leftHandSideKeepsItsParametersInOrder() throws MuParseException {
        LeftHandSide lhs = new MuParser().parseLeftHandSide("P(x1, x2, x3)");

        assertEquals("P", lhs.getName());
        assertEquals(List.of("x1", "x2", "x3"), lhs.getParameters());
    }

    @Test
    void bareNameIsALeftHandSideWithNoParameters() throws MuParseException {
        LeftHandSide lhs = new MuParser().parseLeftHandSide("c");

        assertEquals("c", lhs.getName());
        assertTrue(lhs.getParameters().isEmpty());
    }

    // LeftHandSide.toString() writes a function with no parameters as "c()",
    // and MuFunctionDAO stores that text, so the parser has to read it back.
    @Test
    void leftHandSideReadsBackWhatToStringWrites() throws MuParseException {
        LeftHandSide none = new LeftHandSide("c");
        LeftHandSide some = new LeftHandSide("P");
        some.addParameter("x1");
        some.addParameter("x2");

        LeftHandSide noneParsed = new MuParser().parseLeftHandSide(none.toString());

        assertEquals("c()", none.toString());
        assertEquals("c", noneParsed.getName());
        assertTrue(noneParsed.getParameters().isEmpty());
        assertTrue(new MuParser().parseLeftHandSide("c( )").getParameters().isEmpty());
        assertEquals(List.of("x1", "x2"),
                new MuParser().parseLeftHandSide(some.toString()).getParameters());
    }

    // MuFunctionDAO parses a row's left and right hand sides with one parser,
    // so allowing "c()" on the left must not carry over to the right.
    @Test
    void emptyArgumentListIsStillRejectedAfterALeftHandSide() throws MuParseException {
        MuParser parser = new MuParser();

        parser.parseLeftHandSide("c()");

        assertThrows(MuParseException.class, () -> parser.parse("f()"));
    }

    @Test
    void leftHandSideParametersMustBeVariables() {
        assertThrows(MuParseException.class, () -> new MuParser().parseLeftHandSide("f(0)"));
        assertThrows(MuParseException.class, () -> new MuParser().parseLeftHandSide("f(g(x))"));
        assertThrows(MuParseException.class, () -> new MuParser().parseLeftHandSide("f((x + y))"));
    }

    @Test
    void leftHandSideMustBeANamedFunction() {
        assertThrows(MuParseException.class, () -> new MuParser().parseLeftHandSide("(x + y)"));
        assertThrows(MuParseException.class, () -> new MuParser().parseLeftHandSide("0"));
        assertThrows(MuParseException.class, () -> new MuParser().parseLeftHandSide(null));
    }

    @Test
    void leftHandSideRejectsARepeatedParameter() {
        assertThrows(MuParseException.class, () -> new MuParser().parseLeftHandSide("f(x, x)"));
    }

    @Test
    void leftHandSideErrorQuotesTheInput() {
        MuParseException ex = assertThrows(MuParseException.class,
                () -> new MuParser().parseLeftHandSide("f(x"));

        assertTrue(ex.getMessage().contains("'f(x'"));
    }
}
