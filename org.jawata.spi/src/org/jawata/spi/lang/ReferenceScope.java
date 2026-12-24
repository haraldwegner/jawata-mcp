package org.jawata.spi.lang;

/** The raw values of a references call as the caller gave them: an absent value is null. */
public record ReferenceScope(String scope, String projectKey, Integer maxResults) {
}
