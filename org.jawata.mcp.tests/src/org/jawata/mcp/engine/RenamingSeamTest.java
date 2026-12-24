package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.NullChange;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.RenameRefused;
import org.jawata.spi.lang.Renaming;
import org.jawata.spi.lang.SymbolAddress;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.TestRuntime;
import org.junit.jupiter.api.Test;

/** The rename seam of the language SPI: a language that gives no renaming answers none, and one that gives it hands back its own, and a refusal is a RenameRefused. */
class RenamingSeamTest {

    private static final ProviderContext CONTEXT = new ProviderContext() {
        @Override
        public Reconciler reconciler() {
            return null;
        }

        @Override
        public WorkspaceWrites writes() {
            return WorkspaceWrites.DIRECT;
        }
    };

    /** The members every stand-in language here answers the same way; the renaming is left to the subclass. */
    private static abstract class Base implements LanguageProvider {
        @Override
        public String language() {
            return "stand-in";
        }

        @Override
        public BuildVerdict verdict(ProviderContext context) {
            return null;
        }

        @Override
        public ChangePaths paths(ProviderContext context) {
            return null;
        }

        @Override
        public SymbolAnchors anchors(ProviderContext context) {
            return null;
        }

        @Override
        public Optional<TestRuntime> tests(ProviderContext context) {
            return Optional.empty();
        }

        @Override
        public Optional<LoadedWorkspace> workspace(ProviderContext context) {
            return Optional.empty();
        }

        @Override
        public Set<String> sourceExtensions() {
            return Set.of();
        }

        @Override
        public Optional<SymbolNavigation> navigation(ProviderContext context) {
            return Optional.empty();
        }
    }

    /** A language that does not override renaming. */
    private static final class NoRenaming extends Base {
    }

    /** A language that hands back the renaming it holds. */
    private static final class WithRenaming extends Base {
        private final Renaming renaming;

        WithRenaming(Renaming renaming) {
            this.renaming = renaming;
        }

        @Override
        public Optional<Renaming> renaming(ProviderContext context) {
            return Optional.of(renaming);
        }
    }

    @Test
    void aLanguageThatDoesNotOverrideRenamingAnswersNone() {
        Optional<Renaming> answer = new NoRenaming().renaming(CONTEXT);

        assertTrue(answer.isEmpty(), "a language that gives no renaming answered one");
    }

    @Test
    void aLanguageThatOverridesRenamingHandsBackItsOwnRenaming() {
        Change change = new NullChange();
        List<Path> files = List.of(Path.of("src/A.java"));
        Renaming.Prepared prepared = new Renaming.Prepared(change, files, "rename A");
        Renaming standIn = (at, newName) -> prepared;

        Optional<Renaming> held = new WithRenaming(standIn).renaming(CONTEXT);
        assertTrue(held.isPresent(), "the language's renaming was not handed back");
        assertSame(standIn, held.get());

        Renaming.Prepared got = held.get().rename(new SymbolAddress.Named("A"), "B");
        assertSame(change, got.change(), "the change is not the one the language built");
        assertEquals(files, got.files(), "the files are not the ones the language built");
        assertEquals("rename A", got.summary(), "the summary is not the one the language built");
    }

    @Test
    void aRefusalIsAnUncheckedRenameRefusedCarryingTheLanguagesSentence() {
        Renaming refusing = (at, newName) -> {
            throw new RenameRefused("the language refuses the name " + newName);
        };
        Renaming held = new WithRenaming(refusing).renaming(CONTEXT).orElseThrow();

        RenameRefused refused = assertThrows(RenameRefused.class, () -> held.rename(new SymbolAddress.Named("A"), "B"));

        assertEquals("the language refuses the name B", refused.getMessage());
        assertTrue(RuntimeException.class.isAssignableFrom(RenameRefused.class), "RenameRefused is not an unchecked exception");
    }
}
