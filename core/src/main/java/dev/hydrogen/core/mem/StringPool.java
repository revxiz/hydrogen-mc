package dev.hydrogen.core.mem;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Lock-free fixed-size direct-mapped string canonicalizer for high-churn keys
 * such as NBT compound tags ("id", "Pos", "Motion", "Palette", "Name") and
 * Identifier namespaces ("minecraft", mod IDs).
 *
 * Because the backing array has fixed length (4096 references), it cannot grow
 * unbounded or leak memory like {@link String#intern()}, and reads/writes need
 * no locks. Benign races on identical strings only lose a single dedup hit.
 */
public final class StringPool {
	private static final int SIZE = 4096;
	private static final int MASK = SIZE - 1;
	private static final int MAX_LEN = 48;

	private final String[] table = new String[SIZE];
	private final AtomicLong saved = new AtomicLong();

	public String canonicalize(String s) {
		if (s == null || s.isEmpty() || s.length() > MAX_LEN) {
			return s;
		}

		int idx = mix(s.hashCode()) & MASK;
		String cached = table[idx];

		if (cached != null && cached.equals(s)) {
			if (cached != s) {
				saved.incrementAndGet();
			}

			return cached;
		}

		table[idx] = s;
		return s;
	}

	public long deduplicatedCount() {
		return saved.get();
	}

	public void clear() {
		java.util.Arrays.fill(table, null);
	}

	private static int mix(int h) {
		h ^= (h >>> 16);
		h *= 0x85ebca6b;
		h ^= (h >>> 13);
		return h;
	}
}
