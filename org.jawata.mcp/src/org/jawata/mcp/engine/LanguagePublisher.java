package org.jawata.mcp.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.jawata.mcp.ShippedTools;
import org.jawata.mcp.ShippedTools.Built;
import org.jawata.mcp.tools.Tool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes the engine's tools as languages arrive and leave (Sprint 28k, E19): the tools that name no language straight away, and
 * each bound language's tools when it binds. The engine reports "loading" from the moment it is built until the language its host
 * serves has bound (all of them, when it serves more than one), and only then runs the check that every tool has fed its operations
 * into the registry.
 *
 * <p>A language's tools are built once, when it first appears, and kept until it leaves, so a second language arriving does not
 * rebuild the first one's tools. Every change publishes the whole set again in the order the product publishes it.</p>
 */
public final class LanguagePublisher {

    private static final Logger log = LoggerFactory.getLogger(LanguagePublisher.class);

    private final EngineWhiteboard board;
    private final Built neutral;
    private final Consumer<Built> publish;
    private final EngineState state;
    private final Runnable whenAwaitedLanguageBound;
    private final Set<String> hostLanguages;
    private final Supplier<Set<String>> neededLanguages;

    /** What each bound language contributed. */
    private final Map<ToolSource, List<Tool>> sourceTools = new LinkedHashMap<>();

    /** Whether the published-surface check is still owed: the languages the host serves have not all bound since it last ran. */
    private boolean checkOwed;

    /** True while that check runs, so the engine keeps answering "loading" until it has run. */
    private volatile boolean checking;

    /**
     * Starts publishing: the neutral tools go out now, and every later arrival or departure on {@code board} publishes again.
     *
     * @param board                    where languages arrive
     * @param neutral                  the tools that name no language, built once
     * @param publish                  receives the whole published set each time it changes
     * @param hostLanguages            the languages the host serves; when every one has bound, the published-surface check runs, whether or
     *                                 not any project needs them; empty when the host serves none
     * @param neededLanguages          the languages the workspace's projects need, asked at each call, never stored: the engine is
     *                                 "loading" while this is not empty and not all of them are bound
     * @param state                    told how to ask whether a needed language is still unbound
     * @param whenAwaitedLanguageBound runs once per arrival of the languages the host serves, after they have published their tools
     *                                 and before the engine stops reporting "loading" because of them
     */
    public LanguagePublisher(EngineWhiteboard board, Built neutral, Consumer<Built> publish, Set<String> hostLanguages,
            java.util.function.Supplier<Set<String>> neededLanguages, EngineState state, Runnable whenAwaitedLanguageBound) {
        this.board = board;
        this.neutral = neutral;
        this.publish = publish;
        this.state = state;
        this.whenAwaitedLanguageBound = whenAwaitedLanguageBound;
        this.hostLanguages = Set.copyOf(hostLanguages);
        this.neededLanguages = neededLanguages;
        this.checkOwed = !this.hostLanguages.isEmpty();
        state.awaitingLanguage(this::loadingBecauseOfALanguage);
        board.whenProvidersChange(this::languagesChanged);
        languagesChanged();
    }

    /** Whether the engine is loading because of a language now: a project needs one that has not bound, or the check is running. */
    private boolean loadingBecauseOfALanguage() {
        if (checking) {
            return true;
        }
        Set<String> needed = neededLanguages.get();
        return !needed.isEmpty() && !boundLanguages().containsAll(needed);
    }

    private Set<String> boundLanguages() {
        return board.providers().stream().map(provider -> provider.language()).collect(Collectors.toSet());
    }

    private synchronized void languagesChanged() {
        List<ToolSource> bound = board.providers().stream().filter(ToolSource.class::isInstance)
            .map(ToolSource.class::cast).toList();
        sourceTools.keySet().retainAll(bound);
        for (ToolSource source : bound) {
            sourceTools.computeIfAbsent(source, s -> s.tools(neutral.needs()));
        }
        List<Tool> all = new ArrayList<>(neutral.tools());
        sourceTools.values().forEach(all::addAll);
        Built published = ShippedTools.published(neutral, all);
        publish.accept(published);
        log.info("Published {} tools over {} language(s)", published.tools().size(), board.providers().size());

        if (hostLanguages.isEmpty()) {
            return;
        }
        boolean hostLanguagesBound = boundLanguages().containsAll(hostLanguages);
        if (checkOwed && hostLanguagesBound) {
            checkOwed = false;
            checking = true;
            try {
                whenAwaitedLanguageBound.run();
            } finally {
                checking = false;
            }
        } else if (!checkOwed && !hostLanguagesBound) {
            // A language the host serves has left: the check is owed again when it comes back. Whether the engine is loading
            // meanwhile is asked of the projects, at each call.
            checkOwed = true;
        }
    }
}
