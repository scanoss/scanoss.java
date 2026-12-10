// SPDX-License-Identifier: MIT
/*
 * Copyright (c) 2026, SCANOSS
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package com.scanoss.v3;

import com.scanoss.api.types.model.ComponentResult;
import com.scanoss.api.types.model.FileResult;
import com.scanoss.api.types.model.MatchResult;
import com.scanoss.api.types.model.ScanResult;
import com.scanoss.settings.Bom;
import com.scanoss.settings.Rule;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Applies the match-level BOM rules to a v3 scan result, client-side: {@code bom.include}
 * (identify), {@code bom.ignore} and the ranking threshold. On v2 the engine applied the first
 * two from the context the client sent; v3 takes no context, so the client chooses among the
 * candidates the server returned for each file ({@code max_components}).
 * <p>
 * Port of scanoss.go {@code postprocess.applySelect}, with one rule deciding every interaction: a
 * match an include rule claims is never dropped, by ignore or by the threshold, and it leads its
 * file's candidates. Rules compare the component's canonical PURL ({@code purls[0]}) without
 * versions; a rule with a path applies to files whose path starts with it, as the other BOM rules
 * of this library do.
 * </p>
 */
@Slf4j
public final class V3Selector {
    static final int NONE = 0;
    static final int PURL = 1;
    static final int PURL_VERSION = 2;
    /** The engine's rank for a component it has no ranking information about. */
    static final int UNRANKED = 999;

    private V3Selector() {
    }

    /**
     * Apply include/ignore and the ranking threshold to the result, in place.
     *
     * @param result           v3 scan result (files and component catalog)
     * @param bom              BOM rules, or {@code null}
     * @param rankingThreshold drop matches ranked worse than this; {@code <= 0} disables it
     * @return keys ({@link #key(String, String)}) of the matches an include rule claimed
     */
    public static Set<String> apply(ScanResult result, Bom bom, int rankingThreshold) {
        Set<String> identified = new HashSet<>();
        if (result == null || result.getFiles() == null) {
            return identified;
        }
        List<Rule> include = bom == null || bom.getInclude() == null ? List.of() : bom.getInclude();
        List<Rule> ignore = bom == null || bom.getIgnore() == null ? List.of() : bom.getIgnore();
        if (include.isEmpty() && ignore.isEmpty() && rankingThreshold <= 0) {
            return identified;
        }
        Map<String, ComponentResult> components = result.getComponents() == null
                ? Collections.emptyMap() : result.getComponents();
        boolean dropped = false;
        for (FileResult file : result.getFiles()) {
            if (file.getMatchType() == null || file.getMatchType() == FileResult.MatchTypeEnum.NONE
                    || file.getMatches() == null) {
                continue;
            }
            List<int[]> order = new ArrayList<>(); // [index into matches, score]
            List<MatchResult> matches = file.getMatches();
            for (int i = 0; i < matches.size(); i++) {
                MatchResult m = matches.get(i);
                ComponentResult comp = components.get(m.getUrlHash());
                int score = identifyStrength(include, file.getPath(), comp);
                if (score > NONE) {
                    identified.add(key(file.getPath(), m.getUrlHash()));
                } else if (shouldIgnore(ignore, file.getPath(), comp) || outranked(comp, rankingThreshold)) {
                    dropped = true;
                    continue;
                }
                order.add(new int[]{i, score});
            }
            if (order.isEmpty()) {
                // Every candidate was ignored: report the file as unmatched, keeping path and hashes.
                file.setMatchType(FileResult.MatchTypeEnum.NONE);
                file.setMatches(new ArrayList<>());
                continue;
            }
            // Stable: matches of equal standing keep the server's order.
            order.sort(Comparator.comparingInt((int[] o) -> o[1]).reversed());
            List<MatchResult> kept = new ArrayList<>(order.size());
            for (int[] o : order) {
                kept.add(matches.get(o[0]));
            }
            file.setMatches(kept);
        }
        if (dropped) {
            pruneUnreferenced(result);
        }
        return identified;
    }

    /**
     * Files a path-scoped include rule applies to whose candidates include none of the components
     * those rules name: the server's candidate limit ({@code max_components}) may have cut the
     * declared component off, so these are worth scanning again with every candidate.
     * Unmatched files are not listed: no candidate limit made them unmatched.
     * <p>
     * Rules without a path (a component declared for the whole project, e.g. a dependency) are left
     * out: they apply to every file, and rescanning every file another component matched, with
     * every candidate (thousands for a popular file), would cost far more than the scan. Those
     * rules choose among the candidates the scan returned.
     * </p>
     *
     * @param result v3 scan result (before {@link #apply})
     * @param bom    BOM rules (may be {@code null})
     * @return paths, in the result's order
     */
    public static List<String> unclaimed(ScanResult result, Bom bom) {
        List<String> paths = new ArrayList<>();
        List<Rule> include = bom == null || bom.getInclude() == null ? List.of() : bom.getInclude();
        if (result == null || result.getFiles() == null || include.isEmpty()) {
            return paths;
        }
        Map<String, ComponentResult> components = result.getComponents() == null
                ? Collections.emptyMap() : result.getComponents();
        for (FileResult file : result.getFiles()) {
            if (file.getMatchType() == null || file.getMatchType() == FileResult.MatchTypeEnum.NONE
                    || file.getMatches() == null || file.getMatches().isEmpty()) {
                continue;
            }
            List<Rule> scoped = new ArrayList<>();
            for (Rule r : include) {
                if (r.getPurl() != null && !r.getPurl().isEmpty() && r.getPath() != null && !r.getPath().isEmpty()
                        && pathApplies(r, file.getPath())) {
                    scoped.add(r);
                }
            }
            boolean applies = !scoped.isEmpty();
            boolean claimed = file.getMatches().stream()
                    .anyMatch(m -> identifyStrength(scoped, file.getPath(), components.get(m.getUrlHash())) > NONE);
            if (applies && !claimed) {
                paths.add(file.getPath());
            }
        }
        return paths;
    }

    /**
     * Key of one match: the scanned file and the component it matched.
     *
     * @param path    scanned file path
     * @param urlHash component url_hash
     * @return key
     */
    public static String key(String path, String urlHash) {
        return path + '\u0000' + urlHash;
    }

    static int identifyStrength(List<Rule> rules, String path, ComponentResult comp) {
        int best = NONE;
        for (Rule rule : rules) {
            best = Math.max(best, identifyScore(rule, path, comp));
        }
        return best;
    }

    /**
     * How strongly one include rule claims a match. A rule without a PURL says nothing about which
     * candidate is right, so it claims none. A rule pinning another version still names the
     * component (the user declared it present, only the release differs), as the engine did.
     */
    static int identifyScore(Rule rule, String path, ComponentResult comp) {
        if (rule.getPurl() == null || rule.getPurl().isEmpty() || !pathApplies(rule, path) || !claims(rule, comp)) {
            return NONE;
        }
        String ruleVersion = splitVersion(rule.getPurl())[1];
        if (!ruleVersion.isEmpty() && ruleVersion.equals(stripV(comp.getVersion()))) {
            return PURL_VERSION;
        }
        return PURL;
    }

    static boolean shouldIgnore(List<Rule> rules, String path, ComponentResult comp) {
        for (Rule rule : rules) {
            if (rule.getPurl() == null || rule.getPurl().isEmpty()) {
                continue; // an ignore rule naming no component would drop every match
            }
            if (pathApplies(rule, path) && claims(rule, comp)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a component ranks worse than the threshold. Rank 0 (absent) and 999 (the engine's
     * "no ranking information") mean unranked, not badly ranked, and are never dropped.
     */
    static boolean outranked(ComponentResult comp, int threshold) {
        if (threshold <= 0 || comp == null || comp.getRank() == null) {
            return false;
        }
        int rank = comp.getRank();
        return rank > 0 && rank < UNRANKED && rank > threshold;
    }

    private static boolean pathApplies(Rule rule, String path) {
        return rule.getPath() == null || rule.getPath().isEmpty() || (path != null && path.startsWith(rule.getPath()));
    }

    /**
     * Whether a rule's PURL names this component: compared without versions, against the
     * component's canonical PURL only. Its other PURLs are aliases shared by several candidates
     * (one project mined from several registries); comparing them would let one rule claim every
     * candidate at once.
     */
    static boolean claims(Rule rule, ComponentResult comp) {
        if (comp == null || comp.getPurls() == null || comp.getPurls().isEmpty()) {
            return false;
        }
        String canonical = comp.getPurls().get(0);
        return canonical != null && !canonical.isEmpty()
                && splitVersion(canonical)[0].equals(splitVersion(rule.getPurl())[0]);
    }

    /**
     * Split a PURL into its versionless form and version. The version is after the last "@",
     * only when that "@" follows the last "/" (a scoped npm namespace also has one).
     */
    static String[] splitVersion(String purl) {
        int at = purl.lastIndexOf('@');
        if (at <= 0 || at < purl.lastIndexOf('/')) {
            return new String[]{purl, ""};
        }
        return new String[]{purl.substring(0, at), purl.substring(at + 1)};
    }

    private static String stripV(String version) {
        return version == null ? "" : version;
    }

    /** Drop catalog entries no remaining match references (only ignore removes references). */
    private static void pruneUnreferenced(ScanResult result) {
        if (result.getComponents() == null) {
            return;
        }
        Set<String> used = new HashSet<>();
        for (FileResult f : result.getFiles()) {
            if (f.getMatches() != null) {
                f.getMatches().forEach(m -> used.add(m.getUrlHash()));
            }
        }
        result.getComponents().keySet().retainAll(used);
    }
}
