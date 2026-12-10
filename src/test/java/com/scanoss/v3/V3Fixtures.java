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

/**
 * A completed v3 scan of two files: {@code src/zlib.c} matched as a snippet with two candidates
 * (madler/zlib ranked 1, a fork ranked 40) and {@code src/empty.c} with no match.
 */
public final class V3Fixtures {
    private V3Fixtures() {
    }

    public static String completed(String matchedPath) {
        return "{\"scan_id\":\"018f7b2c-9a3e-7d41-8b6a-2c1d4e5f6a7b\",\"status\":\"completed\",\"files_total\":2,"
                + "\"result\":{"
                + "\"server\":{\"api_version\":\"v0.67.0\",\"engine_version\":\"5.4.20\","
                + "  \"knowledge_base\":{\"monthly_version\":\"26.11\",\"daily_version\":\"26.12.09\"}},"
                + "\"files\":["
                + " {\"path\":\"" + matchedPath + "\",\"source_hash\":\"s1\",\"file_hash\":\"f1\",\"match_type\":\"snippet\","
                + "  \"matches\":["
                + "   {\"url_hash\":\"u-fork\",\"confidence\":\"MEDIUM\",\"oss_file_path\":\"fork/inflate.c\",\"match_percentage\":60,"
                + "    \"input_line_ranges\":[{\"start_line\":10,\"end_line\":40}],\"oss_line_ranges\":[{\"start_line\":110,\"end_line\":140}]},"
                + "   {\"url_hash\":\"u-zlib\",\"confidence\":\"HIGH\",\"oss_file_path\":\"inflate.c\",\"match_percentage\":58,"
                + "    \"input_line_ranges\":[{\"start_line\":10,\"end_line\":40}],\"oss_line_ranges\":[{\"start_line\":100,\"end_line\":130},{\"start_line\":200,\"end_line\":210}]}"
                + "  ]},"
                + " {\"path\":\"src/empty.c\",\"source_hash\":\"s2\",\"file_hash\":\"f2\",\"match_type\":\"none\",\"matches\":[]}"
                + "],"
                + "\"components\":{"
                + " \"u-zlib\":{\"component\":\"zlib\",\"vendor\":\"madler\",\"version\":\"v1.3.1\",\"url\":\"https://github.com/madler/zlib\","
                + "   \"release_date\":\"2024-01-22\",\"rank\":1,\"purls\":[\"pkg:github/madler/zlib\",\"pkg:generic/zlib\"]},"
                + " \"u-fork\":{\"component\":\"zlib-fork\",\"vendor\":\"someone\",\"version\":\"0.9\",\"url\":\"https://github.com/someone/zlib-fork\","
                + "   \"rank\":40,\"purls\":[\"pkg:github/someone/zlib-fork\",\"pkg:generic/zlib\"]}"
                + "}}}";
    }

    public static final String LICENSES = "{\"status\":{\"status\":\"SUCCESS\",\"message\":\"ok\"},\"components\":[{\"purl\":\"pkg:github/madler/zlib\",\"requirement\":\"v1.3.1\","
            + "\"licenses\":[{\"id\":\"Zlib\",\"full_name\":\"zlib License\",\"url\":\"https://spdx.org/licenses/Zlib.html\"}]}]}";

    public static final String LICENSE_EVIDENCE = "{\"status\":{\"status\":\"SUCCESS\",\"message\":\"ok\"},\"components\":[{\"purl\":\"pkg:github/madler/zlib\",\"requirement\":\"v1.3.1\","
            + "\"files\":[{\"file\":\"inflate.c\",\"file_id\":\"0f1e2d3c\",\"detections\":[{\"license_id\":\"Zlib\",\"detector\":\"scancode\",\"confidence\":1.0,\"evidence\":{\"start\":1,\"end\":20},\"source\":\"header_declared\"},"
            + "{\"license_id\":\"Zlib\",\"detector\":\"scancode\",\"confidence\":1.0,\"evidence\":{\"start\":1,\"end\":20},\"source\":\"header_declared\"}]},"
            + "{\"file\":\"other.c\",\"file_id\":\"4b5a6978\",\"detections\":[{\"license_id\":\"MIT\",\"detector\":\"spdx\",\"confidence\":1.0,\"evidence\":{\"start\":1,\"end\":20},\"source\":\"spdx_tag\"}]}]}]}";

    public static final String COPYRIGHT_EVIDENCE = "{\"status\":{\"status\":\"SUCCESS\",\"message\":\"ok\"},\"components\":[{\"purl\":\"pkg:github/madler/zlib\",\"requirement\":\"v1.3.1\","
            + "\"files\":[{\"file\":\"inflate.c\",\"file_id\":\"0f1e2d3c\",\"detections\":[{\"copyright\":\"Copyright (C) 1995-2024 Mark Adler \",\"detector\":\"scanoss\",\"evidence\":{\"start\":1,\"end\":20},\"source\":\"header_declared\"}]}]}]}";
}
