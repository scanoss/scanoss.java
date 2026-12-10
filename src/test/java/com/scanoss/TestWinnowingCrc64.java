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
package com.scanoss;

import com.scanoss.utils.Crc64;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TestWinnowingCrc64 {
    private static final byte[] CONTENTS = ("int main(void) {\n  return 0;\n}\n"
            + "static int add(int a, int b) {\n  return a + b;\n}\n").getBytes(StandardCharsets.UTF_8);

    @Test
    public void crc64KeysTheFileAndSkipsFh2() {
        String wfp = Winnowing.builder().fileHashType(FileHashType.CRC64).build()
                .wfpForContents("src/main.c", false, CONTENTS);
        String first = wfp.split("\n")[0];
        assertEquals("file=" + Crc64.hex(CONTENTS) + "," + CONTENTS.length + ",src/main.c", first);
        assertFalse(wfp.contains("fh2="));
    }

    @Test
    public void md5StaysTheDefault() {
        String wfp = Winnowing.builder().build().wfpForContents("src/main.c", false, CONTENTS);
        assertTrue(wfp.startsWith("file=" + DigestUtils.md5Hex(CONTENTS) + ","));
    }

    @Test
    public void snippetsDoNotDependOnTheFileKey() {
        String md5 = Winnowing.builder().build().wfpForContents("a.c", false, CONTENTS);
        String crc = Winnowing.builder().fileHashType(FileHashType.CRC64).build().wfpForContents("a.c", false, CONTENTS);
        assertEquals(snippets(md5), snippets(crc));
    }

    private static String snippets(String wfp) {
        StringBuilder sb = new StringBuilder();
        for (String line : wfp.split("\n")) {
            if (!line.startsWith("file=") && !line.startsWith("fh2=")) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }
}
