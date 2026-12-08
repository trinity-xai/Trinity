package edu.jhuapl.trinity.data.graph.construction.source;

import edu.jhuapl.trinity.data.messages.llm.SourceSemanticLateIdentityResponse;
import edu.jhuapl.trinity.data.graph.construction.source.SourceSemanticExtractionEngine.Window;
import edu.jhuapl.trinity.data.graph.construction.source.SourceSemanticGraphBuilder.Claim;
import edu.jhuapl.trinity.data.graph.construction.source.SourceSemanticGraphBuilder.Mention;
import edu.jhuapl.trinity.data.graph.construction.source.SourceSemanticGraphBuilder.QuotePart;
import edu.jhuapl.trinity.data.graph.construction.source.LateSemanticIdentityResolution.OccurrenceKey;
import edu.jhuapl.trinity.data.graph.construction.source.LateSemanticIdentityResolution.Identity;
import edu.jhuapl.trinity.data.graph.construction.source.LateSemanticIdentityResolution.DecisionEvidence;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded candidate retrieval and deterministic application of source-anchored proposals.
 * Neither a retrieval score nor the absence of a model action proves identity. */
final class LateSemanticIdentityReconciler {
    // Request-size planning bounds, not extraction or graph size limits.
    private static final int PAIRS_PER_REQUEST = 16;
    private static final int EXCERPT_CHARS = 1000;
    private static final int PROMPT_DATA_CHARS = 30000;
    private static final int ALIAS_CANDIDATES_PER_NAME = 4;
    private static final int TOKEN_POSTING_LIMIT = 128;
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Set<String> GENERIC_SCOPES = Set.of("system", "module", "layer", "platform",
        "network", "organization", "company", "entity", "component", "application", "service",
        "the system", "the module", "the platform", "the network");

    private record LocatedExcerpt(String text, int nameStart, int nameEnd, String sourceAnchor) {
        static final LocatedExcerpt UNLOCATED = new LocatedExcerpt("", -1, -1, null);
    }

    private static final class Occurrence {
        final String ref, name, canonicalName, typedKey;
        final OccurrenceKey key;
        final Window window;
        final String excerpt, sourceAnchor;
        final int nameStart, nameEnd;
        final Set<String> roles = new LinkedHashSet<>();
        Occurrence(String ref, String name, String canonicalName, OccurrenceKey key, Window window) {
            this.ref = ref;
            this.name = name;
            this.canonicalName = canonicalName;
            this.key = key;
            this.typedKey = SourceSemanticGraphBuilder.nameKey(canonicalName, key.kind());
            this.window = window;
            LocatedExcerpt location = locate(window, name, key.passage(), key.quote());
            this.excerpt = location.text();
            this.sourceAnchor = location.sourceAnchor();
            this.nameStart = location.nameStart();
            this.nameEnd = location.nameEnd();
        }
        Map<String, Object> payload() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ref", ref);
            result.put("name", name);
            result.put("provisionalName", canonicalName);
            result.put("kind", key.kind());
            result.put("windowId", key.window());
            result.put("passageId", key.passage());
            result.put("reportedQuote", prefix(key.quote(), 500));
            result.put("sourceExcerpt", excerpt);
            result.put("occurrenceStartInExcerpt", nameStart);
            result.put("occurrenceEndInExcerpt", nameEnd);
            result.put("relationshipHints", roles.stream().limit(4).toList());
            return result;
        }
        int estimatedChars() { return excerpt.length() + Math.min(500, key.quote().length()) + 500
            + roles.stream().limit(4).mapToInt(String::length).sum(); }
    }
    record Pair(String id, Occurrence left, Occurrence right) {
        Map<String, Object> payload() {
            return Map.of("pairId", id, "sameProvisionalIdentity", left.typedKey.equals(right.typedKey),
                "left", left.payload(), "right", right.payload());
        }
    }
    record Batch(String id, List<Pair> pairs) {
        List<Map<String, Object>> payload() { return pairs.stream().map(Pair::payload).toList(); }
    }
    private record Proposed(Pair pair, SourceSemanticLateIdentityResponse.Action action,
                            List<QuotePart> leftParts, List<QuotePart> rightParts) { }
    private record EndpointPair(String left, String right) { }
    private record AliasCandidate(String otherKey, int score) { }

    private final Map<OccurrenceKey, Occurrence> inventory = new LinkedHashMap<>();
    private final Map<String, List<Occurrence>> byName = new LinkedHashMap<>();
    private final Map<String, Window> windows = new HashMap<>();
    private final Map<String, String> aliases;
    private final List<EndpointPair> originalDistinctEndpoints = new ArrayList<>();
    private final Map<String, Integer> rejections = new LinkedHashMap<>();
    private final List<Map<String, Object>> audit = new ArrayList<>();
    private final List<Proposed> proposals = new ArrayList<>();
    private final Set<String> candidateRefs = new HashSet<>();
    private final Set<String> flaggedNames = new HashSet<>();
    private final Set<String> deferredRefs = new HashSet<>();
    private final Set<String> pairKeys = new HashSet<>();
    private final List<Pair> pairs = new ArrayList<>();
    private final Map<String, String> anchorRepresentatives = new LinkedHashMap<>();
    // Retrieval signals only: a different parent/location/operator is not proof of homonymy.
    private final Map<String, Map<String, Set<String>>> scopeHints = new LinkedHashMap<>();
    private int repeatedNames, screenedRepeatedNames, suspiciousRepeatedNames;
    private int weakAliasCandidatesSkipped, explicitAliasCandidates, scopePairs, aliasPairs;
    private int candidateTypedNames;
    private int mentionRecords, endpointRecords, aliasCandidatesOmitted, commonTokensSkipped;
    private int returnedActions, acceptedMerges, acceptedDistinctions, acceptedFlags, deferredMerges;

    LateSemanticIdentityReconciler(List<Window> sourceWindows, List<Mention> mentions,
            List<Claim> claims, Map<String, String> aliases, BooleanSupplier cancelled) {
        this.aliases = Map.copyOf(aliases);
        for (Window window : sourceWindows) windows.put(window.windowId(), window);
        for (Mention m : mentions) {
            SourceSemanticExtractionEngine.checkCancelled(cancelled);
            occurrence(m.name(), m.kind(), m.sourceWindowId(), m.passageId(), m.quote());
            mentionRecords++;
        }
        for (Claim c : claims) {
            SourceSemanticExtractionEngine.checkCancelled(cancelled);
            Occurrence left = occurrence(c.subject(), c.subjectKind(), c.sourceWindowId(), c.passageId(), c.quote());
            Occurrence right = occurrence(c.object(), c.objectKind(), c.sourceWindowId(), c.passageId(), c.quote());
            addRole(left, c.predicate() + " -> " + c.object() + " [" + c.objectKind() + "] (" + c.extractionStage() + ")");
            addRole(right, c.subject() + " [" + c.subjectKind() + "] -> " + c.predicate() + " (" + c.extractionStage() + ")");
            if (Set.of("PART_OF", "LOCATED_IN", "OPERATED_BY").contains(c.predicate())
                    && !left.typedKey.equals(right.typedKey)
                    && containsName(left.excerpt, c.object())
                    && containsName(c.quote(), c.subject()) && containsName(c.quote(), c.object())) {
                scopeHints.computeIfAbsent(left.ref, unused -> new LinkedHashMap<>())
                    .computeIfAbsent(c.predicate(), unused -> new LinkedHashSet<>()).add(right.typedKey);
            }
            endpointRecords += 2;
            // Do not introduce new self assertions by merging previously distinct typed identities.
            if (!left.typedKey.equals(right.typedKey)) originalDistinctEndpoints.add(new EndpointPair(left.ref, right.ref));
        }
        Map<String, String> anchorIndex = new LinkedHashMap<>();
        for (Occurrence occurrence : inventory.values()) {
            byName.computeIfAbsent(occurrence.typedKey, unused -> new ArrayList<>()).add(occurrence);
            String representative = occurrence.sourceAnchor == null ? occurrence.ref
                : anchorIndex.computeIfAbsent(occurrence.typedKey + "|" + occurrence.key.name() + "|" + occurrence.sourceAnchor,
                    unused -> occurrence.ref);
            anchorRepresentatives.put(occurrence.ref, representative);
        }
    }
    private static void addRole(Occurrence occurrence, String role) {
        if (occurrence.roles.size() < 4) occurrence.roles.add(role);
    }
    private Occurrence occurrence(String name, String kind, String window, String passage, String quote) {
        OccurrenceKey key = LateSemanticIdentityResolution.key(name, kind, window, passage, quote);
        return inventory.computeIfAbsent(key, unused -> new Occurrence("o" + (inventory.size() + 1),
            name, aliases.getOrDefault(SourceSemanticGraphBuilder.nameKey(name, kind), name), key, windows.get(window)));
    }
    private static String prefix(String value, int max) {
        if (value.length() <= max) return value;
        int end = max;
        if (Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return value.substring(0, end);
    }
    private static LocatedExcerpt locate(Window window, String name, String passageId, String quote) {
        if (window == null) return LocatedExcerpt.UNLOCATED;
        String text = window.text();
        Pattern literal = namePattern(name);
        int at = -1, length = 0;
        if (!quote.isBlank() && quote.length() <= EXCERPT_CHARS) {
            int hit = text.indexOf(quote);
            Matcher inside = literal.matcher(quote);
            if (hit >= 0 && text.indexOf(quote, hit + 1) < 0 && inside.find()) {
                int start = inside.start(), end = inside.end();
                if (!inside.find()) { at = hit + start; length = end - start; }
            }
        }
        if (at < 0) {
            // Use the original passage attribution, when present, to locate a
            // unique literal name. Otherwise require uniqueness in the window.
            Matcher matcher = literal.matcher(text);
            while (matcher.find()) {
                int start = matcher.start(), end = matcher.end();
                if (passageId != null && window.segments().stream().noneMatch(seg ->
                        passageId.equals(seg.passageId()) && start >= seg.startInWindow() && end <= seg.endInWindow())) continue;
                if (at >= 0) return LocatedExcerpt.UNLOCATED;
                at = start; length = end - start;
            }
        }
        if (at < 0) return LocatedExcerpt.UNLOCATED;
        String anchor = null;
        for (var segment : window.segments()) {
            if (at >= segment.startInWindow() && at + length <= segment.endInWindow()
                    && (passageId == null || passageId.equals(segment.passageId()))) {
                anchor = SourceDocumentIdentity.structuralId("identity-source-occurrence", segment.passageId(),
                    Integer.toString(segment.offsetWithinPassage() + at - segment.startInWindow()), Integer.toString(length));
                break;
            }
        }
        // A name crossing an uncertain slice or contradicting its reported
        // passage cannot be reliably assigned to an exact source occurrence.
        if (anchor == null) return LocatedExcerpt.UNLOCATED;
        int start = Math.max(0, at - (EXCERPT_CHARS - length) / 2);
        int end = Math.min(text.length(), Math.max(at + length, start + EXCERPT_CHARS));
        if (start > 0 && Character.isLowSurrogate(text.charAt(start))) start--;
        if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) end--;
        return new LocatedExcerpt(text.substring(start, end), at - start, at + length - start, anchor);
    }
    private static Pattern namePattern(String name) {
        // Scripts without whitespace word segmentation require literal substring
        // lookup. All accepted proposals still need source-anchored quotes.
        boolean unsegmented = name.codePoints().anyMatch(cp -> {
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            return script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA || script == Character.UnicodeScript.THAI;
        });
        String literal = Pattern.quote(name.strip());
        return Pattern.compile(unsegmented ? literal : "(?<![\\p{L}\\p{N}])" + literal
            + "(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
    private static boolean containsName(String text, String name) {
        return text != null && name != null && !name.isBlank() && namePattern(name).matcher(text).find();
    }
    private static Set<String> tokens(String name) {
        Set<String> result = new LinkedHashSet<>();
        Matcher m = TOKEN.matcher(name.toLowerCase(Locale.ROOT));
        while (m.find()) if (m.group().length() >= 2) result.add(m.group());
        return result;
    }
    private static String acronym(String name) {
        Matcher m = TOKEN.matcher(name.toLowerCase(Locale.ROOT));
        StringBuilder initials = new StringBuilder();
        while (m.find()) initials.appendCodePoint(m.group().codePointAt(0));
        return initials.length() >= 2 ? initials.toString() : "";
    }
    private void addPair(Occurrence left, Occurrence right) {
        if (left == right || anchorRepresentatives.get(left.ref).equals(anchorRepresentatives.get(right.ref))) return;
        if (left.excerpt.isEmpty() || right.excerpt.isEmpty()) {
            if (left.excerpt.isEmpty()) deferredRefs.add(left.ref);
            if (right.excerpt.isEmpty()) deferredRefs.add(right.ref);
            return;
        }
        if (left.ref.compareTo(right.ref) > 0) { Occurrence swap = left; left = right; right = swap; }
        if (!pairKeys.add(left.ref + "|" + right.ref)) return;
        pairs.add(new Pair("i" + (pairs.size() + 1), left, right));
        candidateRefs.add(left.ref); candidateRefs.add(right.ref);
    }
    List<Batch> plan(BooleanSupplier cancelled) {
        // Ordinary recurrence is expected, not an ambiguity signal. Only compare
        // a repeated typed name when anchored claims suggest incompatible scopes
        // (distinct candidates for the same contextual predicate). Never split
        // based on this heuristic alone: the existing source-evidence validator
        // and deterministic conflict checks still decide whether an action applies.
        for (List<Occurrence> group : byName.values()) {
            SourceSemanticExtractionEngine.checkCancelled(cancelled);
            if (group.size() < 2) continue;
            repeatedNames++;
            List<Occurrence> usable = group.stream().filter(o -> !o.excerpt.isEmpty()
                && o.ref.equals(anchorRepresentatives.get(o.ref))).toList();
            for (Occurrence o : group) if (o.excerpt.isEmpty()) deferredRefs.add(o.ref);
            Map<String, Map<String, Set<String>>> anchorHints = new LinkedHashMap<>();
            for (Occurrence o : group) {
                Map<String, Set<String>> hints = scopeHints.get(o.ref);
                if (hints == null) continue;
                Map<String, Set<String>> combined = anchorHints.computeIfAbsent(
                    anchorRepresentatives.get(o.ref), unused -> new LinkedHashMap<>());
                hints.forEach((predicate, values) -> combined.computeIfAbsent(predicate,
                    unused -> new LinkedHashSet<>()).addAll(values));
            }
            // Pick two distinct anchored occurrences with non-overlapping hints
            // for the same predicate. Multiple parents of one occurrence do not
            // themselves establish distinct identities.
            Map<String, Map<String, Occurrence>> representatives = new LinkedHashMap<>();
            Occurrence pivot = null, alternative = null;
            search: for (Occurrence o : usable) {
                for (var hint : anchorHints.getOrDefault(o.ref, Map.of()).entrySet()) {
                    Map<String, Occurrence> prior = representatives.computeIfAbsent(hint.getKey(),
                        unused -> new LinkedHashMap<>());
                    for (Occurrence other : new LinkedHashSet<>(prior.values())) {
                        Set<String> otherHints = anchorHints.get(other.ref).get(hint.getKey());
                        if (java.util.Collections.disjoint(otherHints, hint.getValue())) {
                            pivot = other; alternative = o; break search;
                        }
                    }
                    for (String value : hint.getValue()) prior.putIfAbsent(value, o);
                }
            }
            if (pivot == null) { screenedRepeatedNames++; continue; }
            suspiciousRepeatedNames++;
            int before = pairs.size();
            addPair(pivot, alternative);
            // Cover each located occurrence of the suspect name once. For
            // occurrences sharing the pivot's scope, use the alternative as
            // comparator; this avoids a redundant all-adjacent scan.
            for (Occurrence o : usable) {
                if (o == pivot || o == alternative) continue;
                boolean sharesPivotScope = false;
                for (var hint : anchorHints.getOrDefault(o.ref, Map.of()).entrySet()) {
                    Set<String> pivotValues = anchorHints.getOrDefault(pivot.ref, Map.of()).get(hint.getKey());
                    if (pivotValues != null && !java.util.Collections.disjoint(pivotValues, hint.getValue())) {
                        sharesPivotScope = true; break;
                    }
                }
                addPair(sharesPivotScope ? alternative : pivot, o);
            }
            scopePairs += pairs.size() - before;
        }
        Map<String, Set<String>> index = new LinkedHashMap<>();
        Map<String, Set<String>> terms = new LinkedHashMap<>();
        for (var entry : byName.entrySet()) {
            Occurrence first = entry.getValue().get(0);
            Set<String> keys = new LinkedHashSet<>(tokens(first.canonicalName));
            String ac = acronym(first.canonicalName);
            if (!ac.isEmpty()) keys.add(ac);
            terms.put(entry.getKey(), keys);
            for (String term : keys) index.computeIfAbsent(first.key.kind() + "|" + term,
                unused -> new LinkedHashSet<>()).add(entry.getKey());
        }
        // Name-token/acronym index plus names co-mentioned in actual source excerpts.
        // Common tokens are not a justification for a quadratic candidate expansion.
        for (var entry : byName.entrySet()) {
            SourceSemanticExtractionEngine.checkCancelled(cancelled);
            String key = entry.getKey();
            Occurrence first = entry.getValue().get(0);
            Set<String> candidates = new LinkedHashSet<>();
            Set<String> lookup = new LinkedHashSet<>(terms.get(key));
            for (Occurrence o : entry.getValue()) lookup.addAll(tokens(o.excerpt));
            for (String term : lookup) {
                Set<String> posting = index.getOrDefault(first.key.kind() + "|" + term, Set.of());
                if (posting.size() > TOKEN_POSTING_LIMIT) { commonTokensSkipped++; continue; }
                candidates.addAll(posting);
            }
            candidates.remove(key);
            List<AliasCandidate> ranked = new ArrayList<>();
            for (String other : candidates) {
                SourceSemanticExtractionEngine.checkCancelled(cancelled);
                Occurrence otherFirst = byName.get(other).get(0);
                // The validator requires explicit alias equivalence in a
                // source quote. Shared tokens alone cannot meet that contract.
                boolean explicit = entry.getValue().stream().anyMatch(o ->
                    explicitIn(o.excerpt, o.name, otherFirst.canonicalName))
                    || byName.get(other).stream().anyMatch(o ->
                        explicitIn(o.excerpt, o.name, first.canonicalName));
                if (!explicit) {
                    if (terms.get(key).stream().anyMatch(terms.get(other)::contains)) weakAliasCandidatesSkipped++;
                    continue;
                }
                int score = 100;
                for (String token : terms.get(key)) if (terms.get(other).contains(token)) score += 2;
                ranked.add(new AliasCandidate(other, score));
                explicitAliasCandidates++;
            }
            ranked.sort(Comparator.comparingInt(AliasCandidate::score).reversed().thenComparing(AliasCandidate::otherKey));
            aliasCandidatesOmitted += Math.max(0, ranked.size() - ALIAS_CANDIDATES_PER_NAME);
            for (AliasCandidate candidate : ranked.stream().limit(ALIAS_CANDIDATES_PER_NAME).toList()) {
                List<Occurrence> other = byName.get(candidate.otherKey());
                Occurrence left = representative(entry.getValue(), other.get(0).canonicalName);
                Occurrence right = representative(other, first.canonicalName);
                int before = pairs.size();
                // Both sides must be locatable; the explicit equivalence must
                // apply to the actual occurrence names, not just an alias key.
                if (explicitIn(left.excerpt, left.name, right.name)
                        || explicitIn(right.excerpt, left.name, right.name)) addPair(left, right);
                aliasPairs += pairs.size() - before;
            }
        }
        Set<String> candidateNames = new HashSet<>();
        for (Pair pair : pairs) { candidateNames.add(pair.left.typedKey); candidateNames.add(pair.right.typedKey); }
        candidateTypedNames = candidateNames.size();
        List<Batch> batches = new ArrayList<>();
        List<Pair> current = new ArrayList<>();
        int chars = 0;
        for (Pair pair : pairs) {
            int size = pair.left.estimatedChars() + pair.right.estimatedChars();
            if (!current.isEmpty() && (current.size() >= PAIRS_PER_REQUEST || chars + size > PROMPT_DATA_CHARS)) {
                batches.add(new Batch("late-i" + (batches.size() + 1), List.copyOf(current)));
                current.clear(); chars = 0;
            }
            current.add(pair); chars += size;
        }
        if (!current.isEmpty()) batches.add(new Batch("late-i" + (batches.size() + 1), List.copyOf(current)));
        return List.copyOf(batches);
    }
    Map<String, Integer> planCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("typedNames", byName.size());
        counts.put("candidateTypedNames", candidateTypedNames);
        counts.put("occurrenceGroups", inventory.size());
        counts.put("repeatedTypedNames", repeatedNames);
        counts.put("screenedRepeatedNames", screenedRepeatedNames);
        counts.put("suspiciousRepeatedNames", suspiciousRepeatedNames);
        counts.put("scopePairs", scopePairs);
        counts.put("aliasPairs", aliasPairs);
        counts.put("weakAliasLookupsSkipped", weakAliasCandidatesSkipped);
        counts.put("explicitAliasLookups", explicitAliasCandidates);
        counts.put("candidatePairs", pairs.size());
        return counts;
    }
    private static boolean explicitIn(String quote, String left, String right) {
        if (quote == null || quote.isBlank()) return false;
        String normalizedQuote = Normalizer.normalize(quote, Normalizer.Form.NFKC);
        String lower = normalizedQuote.toLowerCase(Locale.ROOT);
        // Cheap rejection before compiling literal-name matchers for the
        // much larger lexical candidate neighborhood.
        if (!(lower.contains("(") || lower.contains("also known as") || lower.contains("referred to as")
                || lower.contains("hereinafter") || lower.contains("abbreviated") || lower.contains("stands for")
                || lower.contains("short for") || lower.contains("also called"))) return false;
        if (!containsName(quote, left) || !containsName(quote, right)) return false;
        String normalizedLeft = Normalizer.normalize(left, Normalizer.Form.NFKC);
        String normalizedRight = Normalizer.normalize(right, Normalizer.Form.NFKC);
        return SourceSemanticExtractionEngine.explicitEquivalence(normalizedQuote, normalizedLeft, normalizedRight)
            || SourceSemanticExtractionEngine.explicitEquivalence(normalizedQuote, normalizedRight, normalizedLeft);
    }
    private Occurrence representative(List<Occurrence> group, String otherName) {
        List<Occurrence> unique = group.stream().filter(o -> o.ref.equals(anchorRepresentatives.get(o.ref))).toList();
        return unique.stream().filter(o -> explicitIn(o.excerpt, o.name, otherName)).findFirst()
            .orElseGet(() -> unique.stream().filter(o -> !o.excerpt.isEmpty()).findFirst().orElse(group.get(0)));
    }
    void accept(Batch batch, List<SourceSemanticLateIdentityResponse.Action> actions, BooleanSupplier cancelled) {
        Map<String, Pair> supplied = new LinkedHashMap<>();
        for (Pair pair : batch.pairs) supplied.put(pair.id, pair);
        Set<String> used = new HashSet<>();
        for (var action : actions) {
            SourceSemanticExtractionEngine.checkCancelled(cancelled);
            returnedActions++;
            if (action == null) { reject("NULL_ACTION"); continue; }
            Pair pair = supplied.get(action.pairId());
            if (pair == null || !pair.left.ref.equals(action.leftRef()) || !pair.right.ref.equals(action.rightRef())) {
                reject("UNKNOWN_PAIR_OR_OCCURRENCE"); continue;
            }
            if (used.contains(pair.id)) { reject("DUPLICATE_PAIR_ACTION"); continue; }
            String type = action.action();
            if (type == null || !Set.of("MERGE", "DISTINGUISH", "FLAG").contains(type)
                    || action.reason() == null || action.reason().isBlank() || action.reason().length() > 1000) {
                reject("INVALID_ACTION_OR_REASON"); continue;
            }
            if ("FLAG".equals(type)) {
                proposals.add(new Proposed(pair, action, List.of(), List.of())); used.add(pair.id); continue;
            }
            if (!pair.left.key.kind().equals(pair.right.key.kind())) { reject("KIND_CONFLICT"); continue; }
            boolean same = pair.left.typedKey.equals(pair.right.typedKey);
            if ("DISTINGUISH".equals(type) && !same) { reject("ALREADY_DISTINCT_TYPED_NAMES"); continue; }
            List<QuotePart> left = verifiedParts(pair.left, action.leftQuote());
            List<QuotePart> right = verifiedParts(pair.right, action.rightQuote());
            if (left.isEmpty() || right.isEmpty()) { reject("UNSUPPORTED_SOURCE_QUOTE"); continue; }
            if (same) {
                if (!validScope(pair.left, action.leftQuote(), action.leftScope())
                        || !validScope(pair.right, action.rightQuote(), action.rightScope())) {
                    reject("UNSUPPORTED_SCOPE"); continue;
                }
                String ls = SourceSemanticGraphBuilder.normalizeName(action.leftScope());
                String rs = SourceSemanticGraphBuilder.normalizeName(action.rightScope());
                if (("MERGE".equals(type) && !ls.equals(rs)) || ("DISTINGUISH".equals(type)
                        && (ls.equals(rs) || ls.contains(rs) || rs.contains(ls)
                        || left.equals(right) || containsName(action.leftQuote(), action.rightScope())
                        || containsName(action.rightQuote(), action.leftScope())))) {
                    reject("CONFLICTING_SCOPE"); continue;
                }
            } else if (!explicitIn(action.leftQuote(), pair.left.name, pair.right.name)
                    && !explicitIn(action.rightQuote(), pair.left.name, pair.right.name)) {
                reject("NO_EXPLICIT_ALIAS_EQUIVALENCE"); continue;
            }
            proposals.add(new Proposed(pair, action, left, right));
            used.add(pair.id);
        }
    }
    private static boolean validScope(Occurrence o, String quote, String scope) {
        if (scope == null || scope.isBlank() || scope.length() > 160 || !containsName(quote, scope)) return false;
        String normalized = SourceSemanticGraphBuilder.normalizeName(scope);
        return normalized.length() >= 2 && !GENERIC_SCOPES.contains(normalized)
            && !containsName(o.name, scope);
    }
    private static List<QuotePart> verifiedParts(Occurrence o, String quote) {
        if (quote == null || quote.isBlank() || quote.length() > 1200
                || !containsName(quote, o.name) || o.window == null) return List.of();
        int at = o.excerpt.indexOf(quote);
        if (at < 0 || o.excerpt.indexOf(quote, at + 1) >= 0
                || at > o.nameStart || at + quote.length() < o.nameEnd) return List.of();
        return SourceSemanticExtractionEngine.verifyLateIdentityQuote(o.window, o.key.passage(), quote);
    }
    private void reject(String reason) { rejections.merge(reason, 1, Integer::sum); }

    LateSemanticIdentityResolution resolve(int requestCount, BooleanSupplier cancelled) {
        // A deterministic union operation: all distinctions first, then merges.
        // Conflicting merges cannot override explicit distinctions or create a
        // new self-edge from a previously distinct pair of endpoints.
        Map<String, Occurrence> byRef = new LinkedHashMap<>();
        for (Occurrence o : inventory.values()) byRef.put(o.ref, o);
        Union groups = new Union(byRef.keySet());
        // Identical literal source occurrence across overlapping windows or
        // extraction phases can be consolidated without an LLM proposal.
        anchorRepresentatives.forEach(groups::join);
        Set<String> splitKeys = new LinkedHashSet<>();
        Set<String> explicitRefs = new HashSet<>();
        Set<String> ambiguousKeys = new HashSet<>();
        List<EndpointPair> forbidden = new ArrayList<>(originalDistinctEndpoints);
        List<DecisionEvidence> evidence = new ArrayList<>();
        // Conflicting scope assignments to the same literal source occurrence
        // are not resolved by the order in which requests happened to return.
        Map<String, Set<String>> scopesByAnchor = new HashMap<>();
        for (Proposed p : proposals) {
            if (!"FLAG".equals(p.action.action()) && p.pair.left.typedKey.equals(p.pair.right.typedKey)) {
                scopesByAnchor.computeIfAbsent(anchorRepresentatives.get(p.pair.left.ref), unused -> new HashSet<>())
                    .add(SourceSemanticGraphBuilder.normalizeName(p.action.leftScope()));
                scopesByAnchor.computeIfAbsent(anchorRepresentatives.get(p.pair.right.ref), unused -> new HashSet<>())
                    .add(SourceSemanticGraphBuilder.normalizeName(p.action.rightScope()));
            }
        }
        List<Proposed> usable = new ArrayList<>();
        for (Proposed p : proposals.stream().sorted(Comparator.comparingInt(p -> Integer.parseInt(p.pair.id.substring(1)))).toList()) {
            SourceSemanticExtractionEngine.checkCancelled(cancelled);
            if ("FLAG".equals(p.action.action())) {
                flaggedNames.add(p.pair.left.typedKey); flaggedNames.add(p.pair.right.typedKey);
                acceptedFlags++; audit.add(audit(p, "FLAGGED")); continue;
            }
            if (scopesByAnchor.getOrDefault(anchorRepresentatives.get(p.pair.left.ref), Set.of()).size() > 1
                    || scopesByAnchor.getOrDefault(anchorRepresentatives.get(p.pair.right.ref), Set.of()).size() > 1) {
                flaggedNames.add(p.pair.left.typedKey); flaggedNames.add(p.pair.right.typedKey);
                reject("CONFLICTING_OCCURRENCE_SCOPE"); audit.add(audit(p, "DEFERRED_CONFLICTING_SCOPE")); continue;
            }
            usable.add(p);
        }
        Map<String, String> acceptedScopes = new LinkedHashMap<>();
        for (Proposed p : usable) {
            SourceSemanticExtractionEngine.checkCancelled(cancelled);
            if ("DISTINGUISH".equals(p.action.action())) {
                if (groups.root(p.pair.left.ref).equals(groups.root(p.pair.right.ref))) {
                    reject("DISTINCTION_OF_SAME_LITERAL_OCCURRENCE"); audit.add(audit(p, "REJECTED_CONFLICT")); continue;
                }
                splitKeys.add(p.pair.left.typedKey);
                explicitRefs.add(p.pair.left.ref); explicitRefs.add(p.pair.right.ref);
                acceptedScopes.put(p.pair.left.ref, SourceSemanticGraphBuilder.normalizeName(p.action.leftScope()));
                acceptedScopes.put(p.pair.right.ref, SourceSemanticGraphBuilder.normalizeName(p.action.rightScope()));
                forbidden.add(new EndpointPair(p.pair.left.ref, p.pair.right.ref));
                acceptedDistinctions++; audit.add(audit(p, "ACCEPTED"));
                evidence.add(evidence(p));
            }
        }
        ambiguousKeys.addAll(splitKeys); ambiguousKeys.addAll(flaggedNames);
        for (Occurrence o : inventory.values()) {
            // A broad alias merge cannot safely apply to a bucket whose source
            // occurrences were unlocatable; keep its existing provisional identity.
            if (o.sourceAnchor == null) ambiguousKeys.add(o.typedKey);
        }
        // Retain existing name/kind grouping for keys without a supported split.
        for (var entry : byName.entrySet()) {
            if (splitKeys.contains(entry.getKey())) continue;
            List<Occurrence> members = entry.getValue();
            for (int i = 1; i < members.size(); i++) groups.join(members.get(0).ref, members.get(i).ref);
        }
        for (Proposed p : usable) {
            SourceSemanticExtractionEngine.checkCancelled(cancelled);
            if (!"MERGE".equals(p.action.action())) continue;
            boolean same = p.pair.left.typedKey.equals(p.pair.right.typedKey);
            // A document-local alias is unsafe when either bucket has evidence
            // of contextual ambiguity or unlocatable references.
            if (!same && (ambiguousKeys.contains(p.pair.left.typedKey) || ambiguousKeys.contains(p.pair.right.typedKey))) {
                deferredMerges++; flaggedNames.add(p.pair.left.typedKey); flaggedNames.add(p.pair.right.typedKey);
                ambiguousKeys.add(p.pair.left.typedKey); ambiguousKeys.add(p.pair.right.typedKey);
                audit.add(audit(p, "DEFERRED_AMBIGUOUS_ALIAS")); continue;
            }
            String a = groups.root(p.pair.left.ref), b = groups.root(p.pair.right.ref);
            if (!a.equals(b) && conflicts(groups, forbidden, a, b)) {
                reject("MERGE_CONFLICT_OR_SELF_ASSERTION"); audit.add(audit(p, "REJECTED_CONFLICT")); continue;
            }
            if (!a.equals(b)) { groups.join(a, b); acceptedMerges++; }
            if (same && splitKeys.contains(p.pair.left.typedKey)) {
                acceptedScopes.put(p.pair.left.ref, SourceSemanticGraphBuilder.normalizeName(p.action.leftScope()));
                acceptedScopes.put(p.pair.right.ref, SourceSemanticGraphBuilder.normalizeName(p.action.rightScope()));
            }
            explicitRefs.add(p.pair.left.ref); explicitRefs.add(p.pair.right.ref);
            audit.add(audit(p, a.equals(b) ? "ALREADY_SAME" : "ACCEPTED")); evidence.add(evidence(p));
        }
        // Explicit source-backed scope assignments are contextual identity
        // discriminators, not a new hierarchy. Coalesce consistent assignments
        // within a split typed name, unless a distinction or self-edge forbids it.
        int scopeConsolidations = 0;
        Map<String, String> firstByScope = new LinkedHashMap<>();
        Set<String> conflictingScopeRefs = new HashSet<>();
        for (var entry : acceptedScopes.entrySet()) {
            SourceSemanticExtractionEngine.checkCancelled(cancelled);
            Occurrence o = byRef.get(entry.getKey());
            String key = o.typedKey + "\u0000" + entry.getValue();
            String first = firstByScope.putIfAbsent(key, o.ref);
            if (first == null) continue;
            String a = groups.root(first), b = groups.root(o.ref);
            if (a.equals(b)) continue;
            if (conflicts(groups, forbidden, a, b)) {
                conflictingScopeRefs.add(first); conflictingScopeRefs.add(o.ref);
                continue;
            }
            groups.join(a, b); scopeConsolidations++;
            Map<String, Object> note = new LinkedHashMap<>();
            note.put("action", "SCOPE_CONSOLIDATION"); note.put("outcome", "ACCEPTED");
            note.put("leftRef", first); note.put("rightRef", o.ref); note.put("scope", entry.getValue());
            note.put("reviewStatus", "UNREVIEWED"); audit.add(note);
        }
        // Once a split is supported, each unassigned source occurrence remains
        // a separate provisional identity. Do not bridge the resolved scopes
        // by grouping all unresolved occurrences into a single ambiguous hub.
        Set<String> provisionalRoots = new HashSet<>();
        for (String key : splitKeys) {
            Set<String> assignedRoots = new HashSet<>();
            for (Occurrence o : byName.get(key)) if (explicitRefs.contains(o.ref)) assignedRoots.add(groups.root(o.ref));
            for (Occurrence o : byName.get(key)) if (!assignedRoots.contains(groups.root(o.ref)))
                provisionalRoots.add(groups.root(o.ref));
        }
        Map<String, List<Occurrence>> resolved = new LinkedHashMap<>();
        for (Occurrence o : inventory.values()) resolved.computeIfAbsent(groups.root(o.ref), unused -> new ArrayList<>()).add(o);
        Map<String, Set<String>> scopesByRoot = new LinkedHashMap<>();
        for (var entry : acceptedScopes.entrySet()) scopesByRoot.computeIfAbsent(groups.root(entry.getKey()),
            unused -> new LinkedHashSet<>()).add(entry.getValue());
        Map<String, Integer> scopedRootCounts = new HashMap<>();
        for (var entry : resolved.entrySet()) {
            Set<String> scopes = scopesByRoot.getOrDefault(entry.getKey(), Set.of());
            if (scopes.size() == 1) scopedRootCounts.merge(entry.getValue().get(0).typedKey
                + "\u0000" + scopes.iterator().next(), 1, Integer::sum);
        }
        Map<OccurrenceKey, Identity> assignments = new LinkedHashMap<>();
        Map<String, Identity> refs = new LinkedHashMap<>();
        int contextualNodes = 0, provisionalNodes = 0;
        for (var entry : resolved.entrySet()) {
            SourceSemanticExtractionEngine.checkCancelled(cancelled);
            List<Occurrence> members = entry.getValue();
            // Prefer the longer explicitly equated name; lexical tie-breaker.
            Occurrence canonical = members.get(0);
            if (members.stream().map(o -> o.typedKey).distinct().count() > 1) {
                canonical = members.stream().sorted(Comparator
                    .comparingInt((Occurrence o) -> o.canonicalName.length()).reversed()
                    .thenComparing(o -> o.canonicalName)).findFirst().orElseThrow();
            }
            boolean split = members.stream().anyMatch(o -> splitKeys.contains(o.typedKey));
            boolean provisional = provisionalRoots.contains(entry.getKey());
            boolean flag = provisional || members.stream().anyMatch(o -> flaggedNames.contains(o.typedKey)
                || deferredRefs.contains(o.ref) || conflictingScopeRefs.contains(o.ref));
            String discriminator = null;
            Set<String> scopes = scopesByRoot.getOrDefault(entry.getKey(), Set.of());
            String scope = scopes.size() == 1 ? scopes.iterator().next() : null;
            if (split) {
                // Source-context signatures, not model-provided IDs or encounter-order refs.
                TreeSet<String> signatures = new TreeSet<>();
                for (Occurrence o : members) signatures.add(SourceDocumentIdentity.structuralId("identity-occurrence",
                    o.key.name(), o.key.kind(), Objects.toString(o.key.window(), ""),
                    Objects.toString(o.key.passage(), ""), o.key.quote()));
                // Stable across added occurrences when a unique explicit scope
                // exists; use source signatures for provisional/conflicting scopes.
                discriminator = scope != null && !provisional && scopedRootCounts.getOrDefault(
                        canonical.typedKey + "\u0000" + scope, 0) == 1
                    ? SourceDocumentIdentity.structuralId("identity-scope", scope)
                    : SourceDocumentIdentity.structuralId("identity-context", signatures.toArray(String[]::new));
                contextualNodes++;
                if (provisional) provisionalNodes++;
            }
            Identity identity = new Identity(canonical.canonicalName, canonical.key.kind(), discriminator, flag,
                split ? scope : null, provisional);
            for (Occurrence o : members) { assignments.put(o.key, identity); refs.put(o.ref, identity); }
        }
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("lateIdentityRequests", requestCount);
        metrics.put("lateIdentityMentionRecords", mentionRecords);
        metrics.put("lateIdentityEndpointRecords", endpointRecords);
        metrics.put("lateIdentityOccurrenceGroups", inventory.size());
        metrics.put("lateIdentityTypedNames", byName.size());
        metrics.put("lateIdentityCandidatePairs", pairs.size());
        metrics.put("lateIdentityCandidateTypedNames", candidateTypedNames);
        metrics.put("lateIdentityRepeatedTypedNames", repeatedNames);
        metrics.put("lateIdentityScreenedRepeatedNames", screenedRepeatedNames);
        metrics.put("lateIdentitySuspiciousRepeatedNames", suspiciousRepeatedNames);
        metrics.put("lateIdentityScopePairs", scopePairs);
        metrics.put("lateIdentityAliasPairs", aliasPairs);
        metrics.put("lateIdentityWeakAliasLookupsSkipped", weakAliasCandidatesSkipped);
        metrics.put("lateIdentityExplicitAliasLookups", explicitAliasCandidates);
        Set<String> representedAnchors = new HashSet<>();
        for (String ref : candidateRefs) representedAnchors.add(anchorRepresentatives.get(ref));
        long represented = anchorRepresentatives.values().stream().filter(representedAnchors::contains).count();
        metrics.put("lateIdentityOccurrencesDirectlySupplied", candidateRefs.size());
        metrics.put("lateIdentityOccurrencesWithCandidates", represented);
        metrics.put("lateIdentityOccurrencesWithoutCandidates", inventory.size() - represented);
        metrics.put("lateIdentityEquivalentSourceOccurrences", anchorRepresentatives.size()
            - new HashSet<>(anchorRepresentatives.values()).size());
        metrics.put("lateIdentityOccurrencesWithoutSourceContext", inventory.values().stream().filter(o -> o.excerpt.isEmpty()).count());
        metrics.put("lateIdentityDeferredOccurrences", deferredRefs.size());
        metrics.put("lateIdentityAliasCandidatesOmitted", aliasCandidatesOmitted);
        metrics.put("lateIdentityCommonTokenLookupsSkipped", commonTokensSkipped);
        metrics.put("lateIdentityActionsReturned", returnedActions);
        metrics.put("lateIdentityMerges", acceptedMerges);
        metrics.put("lateIdentityScopedConsolidations", scopeConsolidations);
        metrics.put("lateIdentityDistinctions", acceptedDistinctions);
        metrics.put("lateIdentityFlags", acceptedFlags);
        metrics.put("lateIdentityDeferredMerges", deferredMerges);
        metrics.put("lateIdentitySplitTypedNames", splitKeys.size());
        metrics.put("lateIdentityContextualNodes", contextualNodes);
        metrics.put("lateIdentityProvisionalNodes", provisionalNodes);
        metrics.put("lateIdentityRejectedActions", rejections.values().stream().mapToInt(Integer::intValue).sum());
        metrics.put("lateIdentityRejectionReasons", Map.copyOf(rejections));
        return new LateSemanticIdentityResolution(assignments, refs, evidence, audit, metrics);
    }
    private static boolean conflicts(Union groups, List<EndpointPair> forbidden, String a, String b) {
        for (EndpointPair f : forbidden) {
            String x = groups.root(f.left), y = groups.root(f.right);
            if ((x.equals(a) && y.equals(b)) || (x.equals(b) && y.equals(a))) return true;
        }
        return false;
    }

    private static Map<String, Object> audit(Proposed p, String outcome) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("pairId", p.pair.id); record.put("action", p.action.action()); record.put("outcome", outcome);
        record.put("leftRef", p.pair.left.ref); record.put("rightRef", p.pair.right.ref);
        record.put("leftName", p.pair.left.name); record.put("rightName", p.pair.right.name);
        record.put("kind", p.pair.left.key.kind());
        record.put("leftWindow", p.pair.left.key.window()); record.put("rightWindow", p.pair.right.key.window());
        record.put("leftPassage", p.pair.left.key.passage()); record.put("rightPassage", p.pair.right.key.passage());
        record.put("leftScope", p.action.leftScope()); record.put("rightScope", p.action.rightScope());
        record.put("leftQuote", p.action.leftQuote()); record.put("rightQuote", p.action.rightQuote());
        record.put("reason", p.action.reason());
        record.put("reviewStatus", "UNREVIEWED");
        return record;
    }
    private static DecisionEvidence evidence(Proposed p) {
        return new DecisionEvidence(p.pair.left.ref, p.pair.right.ref, p.action.action(), p.leftParts, p.rightParts);
    }
    /** Iterative union-find. Canonical root choice is deterministic. */
    private static final class Union {
        private final Map<String, String> parent = new HashMap<>();
        Union(Collection<String> refs) { for (String ref : refs) parent.put(ref, ref); }
        String root(String ref) {
            String root = ref;
            while (!parent.get(root).equals(root)) root = parent.get(root);
            while (!ref.equals(root)) { String next = parent.get(ref); parent.put(ref, root); ref = next; }
            return root;
        }
        void join(String left, String right) {
            String a = root(left), b = root(right);
            if (!a.equals(b)) { if (a.compareTo(b) < 0) parent.put(b, a); else parent.put(a, b); }
        }
    }
}
