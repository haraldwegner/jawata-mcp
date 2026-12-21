package org.jawata.mcp.tools.fqn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.List;

import org.eclipse.jdt.core.IType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Stage 27, finding 28h-C27-16: a type name that two loaded projects both hold, one as source and one as a class in a jar of the engine's own
 * (the Eclipse bundle ships one), resolves to the source, whichever project is asked first. A stub has no bodies and cannot be a target.
 */
class FqnResolverPrefersSourceTest {

    @Test
    @DisplayName("28h z134: a written parameter matches a generic parameter by its raw type, and a written list is cut only between parameters")
    void aGenericParameterMatchesByItsRawType() {
        assertAll(
            () -> assertTrue(FqnResolver.paramMatches("QList<QGatedStep;>;", "java.util.List"), "java.util.List did not match List<GatedStep>"),
            () -> assertTrue(FqnResolver.paramMatches("QList<QGatedStep;>;", "List"), "List did not match List<GatedStep>"),
            () -> assertTrue(FqnResolver.paramMatches("QList<QString;>;", "java.util.List<java.lang.String>"), "the written type arguments did not match"),
            () -> assertTrue(FqnResolver.paramMatches("[QString;", "java.lang.String..."), "a varargs parameter did not match"),
            () -> assertTrue(!FqnResolver.paramMatches("QList<QString;>;", "java.util.Set"), "CONTROL: another type matched"),
            () -> assertArrayEquals(new String[] {"java.util.Map<String,Integer>", "int"},
                FqnResolver.parameterTypes("java.util.Map<String,Integer>, int"), "a comma inside type arguments cut a parameter in two"));
    }

}
