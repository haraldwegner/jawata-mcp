package org.jawata.cpp;

import java.util.Map;
import java.util.Optional;

import org.jawata.spi.lang.SymbolAnchors;

/** The empty C++ symbol anchors: no free text anchors to a symbol yet, and a symbol is named but never resolved. */
final class CppSymbolAnchors implements SymbolAnchors {

    @Override
    public Optional<String> anchorFor(String freeText) {
        return Optional.empty();
    }

    @Override
    public Map<String, Object> pointer(String symbol) {
        return Map.of("symbol", symbol, "resolved", false);
    }
}
