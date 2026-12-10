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

import com.scanoss.api.types.model.FileResult;
import com.scanoss.api.types.model.ScanEnvelope;
import com.scanoss.api.types.model.ScanResult;
import com.scanoss.settings.Bom;
import com.scanoss.settings.Rule;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TestV3Selector {
    private static ScanResult result() throws Exception {
        return ScanEnvelope.fromJson(V3Fixtures.completed("src/zlib.c")).getResult();
    }

    private static Bom include(String purl, String path) {
        return Bom.builder().include(List.of(Rule.builder().purl(purl).path(path).build())).build();
    }

    private static Bom ignore(String purl) {
        return Bom.builder().ignore(List.of(Rule.builder().purl(purl).build())).build();
    }

    private static FileResult zlibFile(ScanResult r) {
        return r.getFiles().get(0);
    }

    @Test
    public void noRulesNoThresholdLeavesTheResultAlone() throws Exception {
        ScanResult r = result();
        assertTrue(V3Selector.apply(r, null, 0).isEmpty());
        assertEquals("u-fork", zlibFile(r).getMatches().get(0).getUrlHash());
        assertEquals(2, r.getComponents().size());
    }

    @Test
    public void includeIdentifiesAndLeads() throws Exception {
        ScanResult r = result();
        Set<String> identified = V3Selector.apply(r, include("pkg:github/madler/zlib", null), 0);
        assertEquals(Set.of(V3Selector.key("src/zlib.c", "u-zlib")), identified);
        assertEquals("u-zlib", zlibFile(r).getMatches().get(0).getUrlHash());
        assertEquals(2, zlibFile(r).getMatches().size()); // the other candidate is kept, behind
    }

    @Test
    public void includeComparesTheCanonicalPurlWithoutVersion() throws Exception {
        ScanResult r = result();
        // pkg:generic/zlib is an alias of both candidates: it must claim neither
        assertTrue(V3Selector.apply(r, include("pkg:generic/zlib", null), 0).isEmpty());
        // another version of the declared component still claims it
        assertFalse(V3Selector.apply(result(), include("pkg:github/madler/zlib@1.2.0", null), 0).isEmpty());
    }

    @Test
    public void includeHonoursThePathPrefix() throws Exception {
        assertTrue(V3Selector.apply(result(), include("pkg:github/madler/zlib", "lib/"), 0).isEmpty());
        assertFalse(V3Selector.apply(result(), include("pkg:github/madler/zlib", "src/"), 0).isEmpty());
    }

    @Test
    public void ignoreDropsTheCandidateAndItsComponent() throws Exception {
        ScanResult r = result();
        V3Selector.apply(r, ignore("pkg:github/someone/zlib-fork"), 0);
        assertEquals(1, zlibFile(r).getMatches().size());
        assertEquals("u-zlib", zlibFile(r).getMatches().get(0).getUrlHash());
        assertEquals(Set.of("u-zlib"), r.getComponents().keySet());
    }

    @Test
    public void ignoringEveryCandidateLeavesTheFileUnmatched() throws Exception {
        ScanResult r = result();
        Bom bom = Bom.builder().ignore(List.of(Rule.builder().purl("pkg:github/someone/zlib-fork").build(),
                Rule.builder().purl("pkg:github/madler/zlib").build())).build();
        V3Selector.apply(r, bom, 0);
        assertEquals(FileResult.MatchTypeEnum.NONE, zlibFile(r).getMatchType());
        assertTrue(zlibFile(r).getMatches().isEmpty());
        assertEquals("f1", zlibFile(r).getFileHash());
    }

    @Test
    public void thresholdDropsWorseRankedCandidates() throws Exception {
        ScanResult r = result();
        V3Selector.apply(r, null, 10);
        assertEquals(1, zlibFile(r).getMatches().size());
        assertEquals("u-zlib", zlibFile(r).getMatches().get(0).getUrlHash());
    }

    @Test
    public void anIdentifiedMatchSurvivesIgnoreAndThreshold() throws Exception {
        ScanResult r = result();
        Bom bom = Bom.builder()
                .include(List.of(Rule.builder().purl("pkg:github/someone/zlib-fork").build()))
                .ignore(List.of(Rule.builder().purl("pkg:github/someone/zlib-fork").build())).build();
        Set<String> identified = V3Selector.apply(r, bom, 10);
        assertEquals(Set.of(V3Selector.key("src/zlib.c", "u-fork")), identified);
        assertEquals("u-fork", zlibFile(r).getMatches().get(0).getUrlHash());
    }

    @Test
    public void splitVersionKeepsScopedNamespaces() {
        assertEquals("pkg:npm/@scope/name", V3Selector.splitVersion("pkg:npm/@scope/name")[0]);
        assertEquals("1.0.0", V3Selector.splitVersion("pkg:npm/@scope/name@1.0.0")[1]);
    }
}
