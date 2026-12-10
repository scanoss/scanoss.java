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

import com.scanoss.api.types.model.ComponentLicenseInfo;
import com.scanoss.api.types.model.ComponentResult;
import com.scanoss.api.types.model.ComponentsLicenseResponse;
import com.scanoss.api.types.model.CopyrightDetection;
import com.scanoss.api.types.model.CopyrightEvidenceFile;
import com.scanoss.api.types.model.CopyrightEvidenceItem;
import com.scanoss.api.types.model.CopyrightEvidenceResponse;
import com.scanoss.api.types.model.FileResult;
import com.scanoss.api.types.model.KnowledgeBase;
import com.scanoss.api.types.model.LicenseDetection;
import com.scanoss.api.types.model.LicenseEvidenceFile;
import com.scanoss.api.types.model.LicenseEvidenceItem;
import com.scanoss.api.types.model.LicenseEvidenceResponse;
import com.scanoss.api.types.model.LicenseInfo;
import com.scanoss.api.types.model.LineRange;
import com.scanoss.api.types.model.MatchResult;
import com.scanoss.api.types.model.Request;
import com.scanoss.api.types.model.ScanResult;
import com.scanoss.api.types.model.ScanServer;
import com.scanoss.api.types.model.SourceEnum;
import com.scanoss.dto.CopyrightDetails;
import com.scanoss.dto.LicenseDetails;
import com.scanoss.dto.ScanFileDetails;
import com.scanoss.dto.ScanFileResult;
import com.scanoss.dto.ServerDetails;
import com.scanoss.dto.enums.MatchType;
import com.scanoss.dto.enums.StatusType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Turns a v3 scan result into the result model this library has always returned
 * ({@link ScanFileResult} / {@link ScanFileDetails}, the v2 {@code /scan/direct} shape), so callers
 * and the BOM post-processor see the same thing from either protocol.
 * <p>
 * Per file it keeps the leading candidate of each matched block (one for a full-file match, one
 * per distinct input line range for snippets), which is what v2 reported. {@code status} is
 * {@code identified} for a match a {@code bom.include} rule claimed ({@link V3Selector}) and
 * {@code pending} otherwise. Licenses are the ones detected in the matched OSS file
 * ({@code /v3/license/evidence}) followed by the component's declared ones ({@code /v3/licenses});
 * copyrights are the ones detected in the matched OSS file ({@code /v3/copyright/evidence}).
 * </p>
 */
public final class V3Results {
    static final String ALL_LINES = "all";
    /** v2 license source names, by v3 evidence source. */
    static final Map<SourceEnum, String> LICENSE_SOURCES = Map.of(
            SourceEnum.HEADER_DECLARED, "file_header",
            SourceEnum.SPDX_TAG, "file_spdx_tag",
            SourceEnum.NOTICE_DECLARED, "license_file",
            SourceEnum.PROJECT_DECLARED, "license_file",
            SourceEnum.METADATA_DECLARED, "component_declared");
    static final String DECLARED_SOURCE = "component_declared";

    private V3Results() {
    }

    /**
     * The leading candidates of a file: the first match of each matched block, in order. Candidates
     * of one block share its input line ranges; a full-file match has none and is one block.
     *
     * @param file v3 file result (after {@link V3Selector})
     * @return leading matches
     */
    public static List<MatchResult> leads(FileResult file) {
        if (file.getMatches() == null || file.getMatches().isEmpty()
                || file.getMatchType() == null || file.getMatchType() == FileResult.MatchTypeEnum.NONE) {
            return Collections.emptyList();
        }
        Map<String, MatchResult> byBlock = new LinkedHashMap<>();
        for (MatchResult m : file.getMatches()) {
            byBlock.putIfAbsent(ranges(m.getInputLineRanges(), ""), m);
        }
        return new ArrayList<>(byBlock.values());
    }

    /**
     * The components to look licenses and copyrights up for: every leading match's canonical PURL
     * at the matched version, once each.
     *
     * @param result v3 scan result (after {@link V3Selector})
     * @return lookup requests (purl + requirement)
     */
    public static List<Request> lookupRequests(ScanResult result) {
        Map<String, Request> unique = new LinkedHashMap<>();
        if (result == null || result.getFiles() == null) {
            return new ArrayList<>();
        }
        Map<String, ComponentResult> components = components(result);
        for (FileResult file : result.getFiles()) {
            for (MatchResult m : leads(file)) {
                ComponentResult comp = components.get(m.getUrlHash());
                String purl = canonicalPurl(comp);
                if (purl.isEmpty()) {
                    continue;
                }
                String version = comp.getVersion() == null ? "" : comp.getVersion();
                unique.putIfAbsent(compKey(purl, version), new Request().purl(purl)
                        .requirement(version.isEmpty() ? null : version));
            }
        }
        return new ArrayList<>(unique.values());
    }

    /**
     * Convert the result.
     *
     * @param result     v3 scan result (after {@link V3Selector})
     * @param identified match keys an include rule claimed
     * @param decoration licenses and copyrights looked up for the result's components
     * @return one entry per scanned file, in the result's order
     */
    public static List<ScanFileResult> toScanFileResults(ScanResult result, Set<String> identified,
                                                         Decoration decoration) {
        List<ScanFileResult> out = new ArrayList<>();
        if (result == null || result.getFiles() == null) {
            return out;
        }
        Decoration deco = decoration == null ? Decoration.EMPTY : decoration;
        Map<String, ComponentResult> components = components(result);
        ServerDetails server = server(result.getServer());
        for (FileResult file : result.getFiles()) {
            List<ScanFileDetails> details = new ArrayList<>();
            for (MatchResult m : leads(file)) {
                details.add(details(file, m, components.get(m.getUrlHash()), identified, deco, server));
            }
            if (details.isEmpty()) {
                details.add(ScanFileDetails.builder().matchType(MatchType.none).serverDetails(server).build());
            }
            out.add(new ScanFileResult(file.getPath(), details));
        }
        return out;
    }

    private static ScanFileDetails details(FileResult file, MatchResult m, ComponentResult comp,
                                           Set<String> identified, Decoration deco, ServerDetails server) {
        boolean fullFile = file.getMatchType() == FileResult.MatchTypeEnum.FILE;
        String purl = canonicalPurl(comp);
        String version = comp == null || comp.getVersion() == null ? "" : comp.getVersion();
        String ossFile = m.getOssFilePath() != null && !m.getOssFilePath().isEmpty() ? m.getOssFilePath()
                : (comp != null && comp.getFile() != null ? comp.getFile() : file.getPath());
        Integer pct = m.getMatchPercentage();
        String matched = (pct != null ? pct : (fullFile ? 100 : 0)) + "%";
        List<String> purls = comp == null || comp.getPurls() == null ? List.of() : comp.getPurls();
        boolean isIdentified = identified != null && identified.contains(V3Selector.key(file.getPath(), m.getUrlHash()));
        return ScanFileDetails.builder()
                .matchType(fullFile ? MatchType.file : MatchType.snippet)
                .status(isIdentified ? StatusType.identified : StatusType.pending)
                .component(comp == null ? null : comp.getComponent())
                .vendor(comp == null ? null : comp.getVendor())
                .version(comp == null ? null : comp.getVersion())
                .url(comp == null ? null : comp.getUrl())
                .releaseDate(comp == null ? null : comp.getReleaseDate())
                .purls(purls.toArray(new String[0]))
                .urlHash(m.getUrlHash())
                .file(ossFile)
                .matched(matched)
                .lines(fullFile ? ALL_LINES : ranges(m.getInputLineRanges(), ALL_LINES))
                .ossLines(fullFile ? ALL_LINES : ranges(m.getOssLineRanges(), ALL_LINES))
                .fileHash(file.getFileHash())
                // v2 always sends file_url, and callers (ORT) read it as non-null; v3 has no stable
                // file-contents URL to offer, so it is empty rather than absent.
                .fileUrl("")
                .sourceHash(file.getSourceHash())
                .serverDetails(server)
                .licenseDetails(deco.licenses(purl, version, ossFile).toArray(new LicenseDetails[0]))
                .copyrightDetails(deco.copyrights(purl, version, ossFile).toArray(new CopyrightDetails[0]))
                .build();
    }

    static String ranges(List<LineRange> ranges, String whenEmpty) {
        if (ranges == null || ranges.isEmpty()) {
            return whenEmpty;
        }
        return ranges.stream().map(r -> r.getStartLine() + "-" + r.getEndLine()).collect(Collectors.joining(","));
    }

    private static ServerDetails server(ScanServer s) {
        if (s == null) {
            return new ServerDetails(null, new ServerDetails.KbVersion(null, null));
        }
        KnowledgeBase kb = s.getKnowledgeBase();
        String version = s.getEngineVersion() != null ? s.getEngineVersion() : s.getApiVersion();
        return new ServerDetails(version, new ServerDetails.KbVersion(
                kb == null ? null : kb.getMonthlyVersion(), kb == null ? null : kb.getDailyVersion()));
    }

    private static Map<String, ComponentResult> components(ScanResult result) {
        return result.getComponents() == null ? Collections.emptyMap() : result.getComponents();
    }

    static String canonicalPurl(ComponentResult comp) {
        if (comp == null || comp.getPurls() == null || comp.getPurls().isEmpty() || comp.getPurls().get(0) == null) {
            return "";
        }
        return V3Selector.splitVersion(comp.getPurls().get(0))[0];
    }

    static String compKey(String purl, String version) {
        return purl + '\u0000' + (version == null ? "" : version);
    }

    /**
     * Licenses and copyrights looked up for the components of a scan, indexed for the converter.
     */
    public static final class Decoration {
        static final Decoration EMPTY = new Decoration(Map.of(), Map.of(), Map.of());

        private final Map<String, List<LicenseDetails>> declared;     // purl+version
        private final Map<String, Map<String, List<LicenseDetails>>> fileLicenses; // purl+version -> file -> licenses
        private final Map<String, Map<String, List<CopyrightDetails>>> copyrights; // purl+version -> file -> copyrights

        private Decoration(Map<String, List<LicenseDetails>> declared,
                           Map<String, Map<String, List<LicenseDetails>>> fileLicenses,
                           Map<String, Map<String, List<CopyrightDetails>>> copyrights) {
            this.declared = declared;
            this.fileLicenses = fileLicenses;
            this.copyrights = copyrights;
        }

        /**
         * Index the lookup answers. Any of them may be {@code null} (not looked up, or failed).
         *
         * @param licenses          {@code /v3/licenses}
         * @param licenseEvidence   {@code /v3/license/evidence}
         * @param copyrightEvidence {@code /v3/copyright/evidence}
         * @return decoration
         */
        public static Decoration of(ComponentsLicenseResponse licenses, LicenseEvidenceResponse licenseEvidence,
                                    CopyrightEvidenceResponse copyrightEvidence) {
            Map<String, List<LicenseDetails>> declared = new HashMap<>();
            if (licenses != null && licenses.getComponents() != null) {
                for (ComponentLicenseInfo c : licenses.getComponents()) {
                    if (c.getPurl() == null || c.getLicenses() == null) {
                        continue;
                    }
                    List<LicenseDetails> list = declared.computeIfAbsent(compKey(c.getPurl(), c.getRequirement()),
                            k -> new ArrayList<>());
                    for (LicenseInfo l : c.getLicenses()) {
                        if (l.getId() != null && !l.getId().isEmpty()) {
                            list.add(LicenseDetails.builder().name(l.getId()).source(DECLARED_SOURCE)
                                    .url(l.getUrl()).build());
                        }
                    }
                }
            }
            Map<String, Map<String, List<LicenseDetails>>> fileLicenses = new HashMap<>();
            if (licenseEvidence != null && licenseEvidence.getComponents() != null) {
                for (LicenseEvidenceItem c : licenseEvidence.getComponents()) {
                    if (c.getPurl() == null || c.getFiles() == null) {
                        continue;
                    }
                    for (LicenseEvidenceFile f : c.getFiles()) {
                        if (f.getDetections() == null) {
                            continue;
                        }
                        List<LicenseDetails> list = fileLicenses
                                .computeIfAbsent(compKey(c.getPurl(), c.getRequirement()), k -> new HashMap<>())
                                .computeIfAbsent(f.getFile() == null ? "" : f.getFile(), k -> new ArrayList<>());
                        for (LicenseDetection d : f.getDetections()) {
                            if (d.getLicenseId() != null && !d.getLicenseId().isEmpty()) {
                                list.add(LicenseDetails.builder().name(d.getLicenseId())
                                        .source(LICENSE_SOURCES.getOrDefault(d.getSource(), "file_header")).build());
                            }
                        }
                    }
                }
            }
            Map<String, Map<String, List<CopyrightDetails>>> copyrights = new HashMap<>();
            if (copyrightEvidence != null && copyrightEvidence.getComponents() != null) {
                for (CopyrightEvidenceItem c : copyrightEvidence.getComponents()) {
                    if (c.getPurl() == null || c.getFiles() == null) {
                        continue;
                    }
                    for (CopyrightEvidenceFile f : c.getFiles()) {
                        if (f.getDetections() == null) {
                            continue;
                        }
                        List<CopyrightDetails> list = copyrights
                                .computeIfAbsent(compKey(c.getPurl(), c.getRequirement()), k -> new HashMap<>())
                                .computeIfAbsent(f.getFile() == null ? "" : f.getFile(), k -> new ArrayList<>());
                        for (CopyrightDetection d : f.getDetections()) {
                            if (d.getCopyright() != null && !d.getCopyright().isBlank()) {
                                list.add(new CopyrightDetails(d.getCopyright().trim(),
                                        LICENSE_SOURCES.getOrDefault(d.getSource(), "file_header")));
                            }
                        }
                    }
                }
            }
            return new Decoration(declared, fileLicenses, copyrights);
        }

        /** Licenses of a match: detected in its OSS file, then declared by the component; deduplicated. */
        List<LicenseDetails> licenses(String purl, String version, String ossFile) {
            Set<String> seen = new LinkedHashSet<>();
            List<LicenseDetails> out = new ArrayList<>();
            for (List<LicenseDetails> source : List.of(
                    forFile(fileLicenses.get(compKey(purl, version)), ossFile),
                    declared.getOrDefault(compKey(purl, version), List.of()))) {
                for (LicenseDetails l : source) {
                    if (seen.add(l.getName() + '\u0000' + l.getSource())) {
                        out.add(l);
                    }
                }
            }
            return out;
        }

        /** Copyrights detected in a match's OSS file, deduplicated by statement. */
        List<CopyrightDetails> copyrights(String purl, String version, String ossFile) {
            Set<String> seen = new LinkedHashSet<>();
            List<CopyrightDetails> out = new ArrayList<>();
            for (CopyrightDetails c : forFile(copyrights.get(compKey(purl, version)), ossFile)) {
                if (seen.add(c.getName())) {
                    out.add(c);
                }
            }
            return out;
        }

        /**
         * The evidence of one OSS file. The evidence services name a file by one of the paths it
         * has in the component (the same content can sit at {@code inflate.c} and
         * {@code zlib-1.3.1/inflate.c}), not always the one the scan matched, so a path that is a
         * whole-segment suffix of the other counts when no path is equal.
         */
        static <T> List<T> forFile(Map<String, List<T>> byFile, String ossFile) {
            if (byFile == null || ossFile == null || ossFile.isEmpty()) {
                return List.of();
            }
            List<T> exact = byFile.get(ossFile);
            if (exact != null) {
                return exact;
            }
            String best = null;
            for (String file : byFile.keySet()) {
                if (file.isEmpty() || !(file.endsWith("/" + ossFile) || ossFile.endsWith("/" + file))) {
                    continue;
                }
                // Several variants: the shortest path, then the lexically first, so the choice is stable.
                if (best == null || file.length() < best.length()
                        || (file.length() == best.length() && file.compareTo(best) < 0)) {
                    best = file;
                }
            }
            return best == null ? List.of() : byFile.get(best);
        }
    }
}
