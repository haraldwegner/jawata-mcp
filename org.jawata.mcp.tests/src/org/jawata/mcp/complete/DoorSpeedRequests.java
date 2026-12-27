package org.jawata.mcp.complete;

import java.nio.file.Path;
import java.util.List;

/**
 * Test side only: the keystroke requests of the drawn check entries for the door speed measurement. It is a public
 * bridge to the package-private ComboEntries and ComboMeasurement, so that org.jawata.mcp.agent can read the requests.
 */
public final class DoorSpeedRequests {

	private DoorSpeedRequests() {
	}

	/** The keystroke requests of the first count drawn check entries, as {before, prefix} pairs. Stub. */
	public static List<String[]> keystrokes(Path checkJsonl, int count) {
		java.nio.file.Path agents = checkJsonl.resolveSibling("agent-answers.jsonl");
		try {
			if (!java.nio.file.Files.exists(agents)) {
				java.nio.file.Files.writeString(agents, "");
			}
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
		List<ComboEntries.Entry> all = ComboEntries.load(checkJsonl, agents);
		List<ComboEntries.Entry> drawn = ComboEntries.drawn(all, Math.min(200, all.size()), ComboMeasurement.SEED);
		List<String[]> out = new java.util.ArrayList<>();
		for (ComboEntries.Entry entry : drawn.subList(0, Math.min(count, drawn.size()))) {
			String tail = ComboMeasurement.agentTail(entry.agent());
			java.util.regex.Matcher match = ComboMeasurement.WORD.matcher(entry.text());
			while (match.find()) {
				String word = match.group();
				String before = ComboMeasurement.before(tail, entry.text().substring(0, match.start()));
				for (int t = 0; t < word.length(); t++) {
					out.add(new String[] {before, word.substring(0, t)});
				}
			}
		}
		return out;
	}
}
