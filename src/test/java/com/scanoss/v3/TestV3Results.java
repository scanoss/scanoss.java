// SPDX-License-Identifier: MIT
/*
 * Copyright (c) 2024, SCANOSS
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

import com.scanoss.api.types.model.ComponentsLicenseResponse;
import com.scanoss.api.types.model.CopyrightEvidenceResponse;
import com.scanoss.api.types.model.LicenseEvidenceResponse;
import com.scanoss.api.types.model.Request;
import com.scanoss.api.types.model.ScanEnvelope;
import com.scanoss.api.types.model.ScanResult;
import com.scanoss.dto.ScanFileDetails;
import com.scanoss.dto.ScanFileResult;
import com.scanoss.dto.enums.MatchType;
import com.scanoss.dto.enums.StatusType;
import com.scanoss.settings.Bom;
import com.scanoss.settings.Rule;
import com.scanoss.utils.JsonUtils;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class TestV3Results {
    private static V3Results.Decoration decoration() throws Exception {
        return V3Results.Decoration.of(ComponentsLicenseResponse.fromJson(V3Fixtures.LICENSES),
                LicenseEvidenceResponse.fromJson(V3Fixtures.LICENSE_EVIDENCE),
                CopyrightEvidenceResponse.fromJson(V3Fixtures.COPYRIGHT_EVIDENCE));
    }

    private static ScanResult identifiedZlib(Set<String>[] identified) throws Exception {
        ScanResult r = ScanEnvelope.fromJson(V3Fixtures.completed("src/zlib.c")).getResult();
        Bom bom = Bom.builder().include(List.of(Rule.builder().purl("pkg:github/madler/zlib").build())).build();
        identified[0] = V3Selector.apply(r, bom, 0);
        return r;
    }

    @Test
    @SuppressWarnings("unchecked")
    public void lookupRequestsAreTheLeadComponentsOnce() throws Exception {
        Set<String>[] identified = new Set[1];
        List<Request> requests = V3Results.lookupRequests(identifiedZlib(identified));
        assertEquals(1, requests.size());
        assertEquals("pkg:github/madler/zlib", requests.get(0).getPurl());
        assertEquals("v1.3.1", requests.get(0).getRequirement());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void identifiedSnippetMapsToTheV2Shape() throws Exception {
        Set<String>[] identified = new Set[1];
        ScanResult r = identifiedZlib(identified);
        List<ScanFileResult> out = V3Results.toScanFileResults(r, identified[0], decoration());
        assertEquals(2, out.size());

        ScanFileResult zlib = out.get(0);
        assertEquals("src/zlib.c", zlib.getFilePath());
        assertEquals(1, zlib.getFileDetails().size()); // one block, one lead
        ScanFileDetails d = zlib.getFileDetails().get(0);
        assertEquals(MatchType.snippet, d.getMatchType());
        assertEquals(StatusType.identified, d.getStatus());
        assertEquals("zlib", d.getComponent());
        assertEquals("madler", d.getVendor());
        assertEquals("v1.3.1", d.getVersion());
        assertEquals("https://github.com/madler/zlib", d.getUrl());
        assertEquals("2024-01-22", d.getReleaseDate());
        assertArrayEquals(new String[]{"pkg:github/madler/zlib", "pkg:generic/zlib"}, d.getPurls());
        assertEquals("inflate.c", d.getFile());
        assertEquals("58%", d.getMatched());
        assertEquals("10-40", d.getLines());
        assertEquals("100-130,200-210", d.getOssLines());
        assertEquals("f1", d.getFileHash());
        assertEquals("s1", d.getSourceHash());
        assertEquals("u-zlib", d.getUrlHash());
        assertEquals("", d.getFileUrl()); // present (v2 callers read it as non-null), but no URL to offer
        assertEquals("5.4.20", d.getServerDetails().getVersion());
        assertEquals("26.11", d.getServerDetails().getKbVersion().getMonthly());

        // file evidence first (deduplicated), then the declared license
        assertEquals(2, d.getLicenseDetails().length);
        assertEquals("Zlib", d.getLicenseDetails()[0].getName());
        assertEquals("file_header", d.getLicenseDetails()[0].getSource());
        assertEquals("Zlib", d.getLicenseDetails()[1].getName());
        assertEquals("component_declared", d.getLicenseDetails()[1].getSource());

        assertEquals(1, d.getCopyrightDetails().length);
        assertEquals("Copyright (C) 1995-2024 Mark Adler", d.getCopyrightDetails()[0].getName());

        ScanFileDetails none = out.get(1).getFileDetails().get(0);
        assertEquals(MatchType.none, none.getMatchType());
        assertNotNull(none.getServerDetails());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void evidenceUnderAnotherPathOfTheSameFileStillAttaches() throws Exception {
        Set<String>[] identified = new Set[1];
        ScanResult r = identifiedZlib(identified);
        V3Results.Decoration deco = V3Results.Decoration.of(null,
                LicenseEvidenceResponse.fromJson(V3Fixtures.LICENSE_EVIDENCE.replace("\"file\":\"inflate.c\"", "\"file\":\"zlib-1.3.1/inflate.c\"")),
                CopyrightEvidenceResponse.fromJson(V3Fixtures.COPYRIGHT_EVIDENCE.replace("\"file\":\"inflate.c\"", "\"file\":\"zlib-1.3.1/inflate.c\"")));
        ScanFileDetails d = V3Results.toScanFileResults(r, identified[0], deco).get(0).getFileDetails().get(0);
        assertEquals("Zlib", d.getLicenseDetails()[0].getName());
        assertEquals(1, d.getCopyrightDetails().length);
    }

    @Test
    public void forFilePrefersTheExactPathThenTheShortestSuffix() {
        java.util.Map<String, List<String>> byFile = new java.util.HashMap<>();
        byFile.put("a/b/inflate.c", List.of("long"));
        byFile.put("b/inflate.c", List.of("short"));
        byFile.put("xinflate.c", List.of("not a segment"));
        assertEquals(List.of("short"), V3Results.Decoration.forFile(byFile, "inflate.c"));
        byFile.put("inflate.c", List.of("exact"));
        assertEquals(List.of("exact"), V3Results.Decoration.forFile(byFile, "inflate.c"));
        assertEquals(List.of("exact"), V3Results.Decoration.forFile(byFile, "zlib-1.3.1/inflate.c"));
        assertEquals(List.of(), V3Results.Decoration.forFile(byFile, "deflate.c"));
    }

    @Test
    public void withoutRulesTheServerLeadIsPending() throws Exception {
        ScanResult r = ScanEnvelope.fromJson(V3Fixtures.completed("src/zlib.c")).getResult();
        List<ScanFileResult> out = V3Results.toScanFileResults(r, Set.of(), null);
        ScanFileDetails d = out.get(0).getFileDetails().get(0);
        assertEquals("zlib-fork", d.getComponent());
        assertEquals(StatusType.pending, d.getStatus());
        assertEquals(0, d.getLicenseDetails().length);
    }

    @Test
    public void outputRoundTripsThroughTheV2Json() throws Exception {
        ScanResult r = ScanEnvelope.fromJson(V3Fixtures.completed("src/zlib.c")).getResult();
        List<String> json = JsonUtils.toRawJsonString(V3Results.toScanFileResults(r, Set.of(), decoration()));
        List<ScanFileResult> back = JsonUtils.toScanFileResults(json);
        assertEquals("src/zlib.c", back.get(0).getFilePath());
        assertEquals(MatchType.snippet, back.get(0).getFileDetails().get(0).getMatchType());
        assertEquals("10-40", back.get(0).getFileDetails().get(0).getLines());
    }
}
