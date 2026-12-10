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
package com.scanoss;

/**
 * Hash that identifies a whole file on the {@code file=} line of a WFP.
 * <p>
 * The v2 scan API ({@code /scan/direct}) is keyed by MD5. The v3 scan API
 * ({@code /v3/wfp/scan}) is keyed by CRC64 (ECMA, the "CRC-64/XZ" variant) and
 * returns nothing for an MD5-keyed file, so a v3 scan must fingerprint with CRC64.
 * </p>
 */
public enum FileHashType {
    /** 32 hex digits; the v2 key. Also emits the {@code fh2=} opposite-line-ending hash. */
    MD5,
    /** 16 hex digits; the v3 key, the same value scanoss.go and scanoss.py v3 clients send. */
    CRC64
}
