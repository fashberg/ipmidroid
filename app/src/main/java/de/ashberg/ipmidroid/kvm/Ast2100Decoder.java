/*
 * ASPEED AST2100-Familie Videodecoder (JPEG-ähnliche DCT-Blöcke + VQ-Blöcke), wie ihn die AST2xxx-Videoengine
 * in BMCs erzeugt (AMI MegaRAC, Supermicro/ATEN iKVM).
 *
 * This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy of the MPL was not
 * distributed with this file (see LICENSES/MPL-2.0.txt), You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Java-Portierung des Decoders von Kevin Kelley aus dessen noVNC-Fork, dort laut Autor das Ergebnis von
 * Clean-Room-Reverse-Engineering: https://github.com/kelleyk/noVNC/tree/bmc-support/core/ast2100
 *   (c) Copyright 2015-2017 Kevin Kelley <kelleyk@kelleyk.net>
 *   (c) Copyright 2026 Folke Ashberg (Portierung und Änderungen)
 *
 * Änderungen gegenüber dem Original: eigene Gleitkomma-IDCT (die Festkomma-IDCT des Originals verliert bei
 * kontrastreichem Text hochfrequente Anteile), Ausgabe direkt in einen ARGB-Framebuffer, Bitstrom über ein long-Register,
 * Kontrollcodes 4/0xC (alternative Quantisierungstabelle) unterstützt.
 */
package de.ashberg.ipmidroid.kvm;

public final class Ast2100Decoder {
    // ---------------------------------------------------------------- Konstanten
    private static final int[] ZIGZAG = {
            0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5,
            12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7, 14, 21, 28,
            35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51,
            58, 59, 52, 45, 38, 31, 39, 46, 53, 60, 61, 54, 47, 55, 62, 63};

    private static final int[] BITS_DC_LUMA = {0, 0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0};
    private static final int[] BITS_DC_CHROMA = {0, 0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0};
    private static final int[] HUFFVAL_DC = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11};
    private static final int[] BITS_AC_LUMA = {0, 0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7d};
    private static final int[] HUFFVAL_AC_LUMA = {
            0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12, 0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
            0x22, 0x71, 0x14, 0x32, 0x81, 0x91, 0xa1, 0x08, 0x23, 0x42, 0xb1, 0xc1, 0x15, 0x52, 0xd1, 0xf0,
            0x24, 0x33, 0x62, 0x72, 0x82, 0x09, 0x0a, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x25, 0x26, 0x27, 0x28,
            0x29, 0x2a, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49,
            0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
            0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7a, 0x83, 0x84, 0x85, 0x86, 0x87, 0x88, 0x89,
            0x8a, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9a, 0xa2, 0xa3, 0xa4, 0xa5, 0xa6, 0xa7,
            0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xb9, 0xba, 0xc2, 0xc3, 0xc4, 0xc5,
            0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda, 0xe1, 0xe2,
            0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9, 0xea, 0xf1, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8,
            0xf9, 0xfa};
    private static final int[] BITS_AC_CHROMA = {0, 0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77};
    private static final int[] HUFFVAL_AC_CHROMA = {
            0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21, 0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71,
            0x13, 0x22, 0x32, 0x81, 0x08, 0x14, 0x42, 0x91, 0xa1, 0xb1, 0xc1, 0x09, 0x23, 0x33, 0x52, 0xf0,
            0x15, 0x62, 0x72, 0xd1, 0x0a, 0x16, 0x24, 0x34, 0xe1, 0x25, 0xf1, 0x17, 0x18, 0x19, 0x1a, 0x26,
            0x27, 0x28, 0x29, 0x2a, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48,
            0x49, 0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68,
            0x69, 0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7a, 0x82, 0x83, 0x84, 0x85, 0x86, 0x87,
            0x88, 0x89, 0x8a, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9a, 0xa2, 0xa3, 0xa4, 0xa5,
            0xa6, 0xa7, 0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xb9, 0xba, 0xc2, 0xc3,
            0xc4, 0xc5, 0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda,
            0xe2, 0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9, 0xea, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8,
            0xf9, 0xfa};

    // Die 12 Quantisierungsstufen der AST-Videoengine (0 = gröbste, 11 = feinste), Werte aus Kelleys
    // ATEN_QT_LUMA/ATEN_QT_CHROMA (skalierte Standard-JPEG-Tabellen, Zeilenreihenfolge)
    static final int[][] QT_LUMA = {
            {20, 13, 12, 20, 30, 50, 63, 76, 15, 15, 17, 23, 32, 72, 75, 68, 17, 16, 20, 30, 50, 71, 86, 70, 17, 21, 27, 36, 63, 108, 100, 77, 22, 27, 46, 70, 85, 136, 128, 96, 30, 43, 68, 80, 101, 130, 141, 115, 61, 80, 97, 108, 128, 151, 150, 126, 90, 115, 118, 122, 140, 125, 128, 123},
            {17, 12, 10, 17, 26, 43, 55, 66, 13, 13, 15, 20, 28, 63, 65, 60, 15, 14, 17, 26, 43, 62, 75, 61, 15, 18, 24, 31, 55, 95, 87, 67, 19, 24, 40, 61, 74, 119, 112, 84, 26, 38, 60, 70, 88, 113, 123, 100, 53, 70, 85, 95, 112, 132, 131, 110, 78, 100, 103, 107, 122, 109, 112, 108},
            {14, 9, 9, 14, 21, 36, 46, 55, 10, 10, 12, 17, 23, 52, 54, 49, 12, 11, 14, 21, 36, 51, 62, 50, 12, 15, 19, 26, 46, 78, 72, 56, 16, 19, 33, 50, 61, 98, 93, 69, 21, 31, 49, 58, 73, 94, 102, 83, 44, 58, 70, 78, 93, 109, 108, 91, 65, 83, 86, 88, 101, 90, 93, 89},
            {11, 7, 7, 11, 17, 28, 36, 43, 8, 8, 10, 13, 18, 41, 43, 39, 10, 9, 11, 17, 28, 40, 49, 40, 10, 12, 15, 20, 36, 62, 57, 44, 12, 15, 26, 40, 48, 78, 74, 55, 17, 25, 39, 46, 58, 74, 81, 66, 35, 46, 56, 62, 74, 86, 86, 72, 51, 66, 68, 70, 80, 71, 74, 71},
            {9, 6, 5, 9, 13, 22, 28, 34, 6, 6, 7, 10, 14, 32, 33, 30, 7, 7, 9, 13, 22, 32, 38, 31, 7, 9, 12, 16, 28, 48, 45, 34, 10, 12, 20, 31, 38, 61, 57, 43, 13, 19, 30, 36, 45, 58, 63, 51, 27, 36, 43, 48, 57, 68, 67, 56, 40, 51, 53, 55, 63, 56, 57, 55},
            {6, 4, 3, 6, 9, 15, 19, 22, 4, 4, 5, 7, 9, 21, 22, 20, 5, 4, 6, 9, 15, 21, 25, 21, 5, 6, 8, 10, 19, 32, 30, 23, 6, 8, 13, 21, 25, 40, 38, 28, 9, 13, 20, 24, 30, 39, 42, 34, 18, 24, 29, 32, 38, 45, 45, 37, 27, 34, 35, 36, 42, 37, 38, 37},
            {3, 2, 1, 3, 4, 7, 9, 11, 2, 2, 2, 3, 4, 10, 11, 10, 2, 2, 3, 4, 7, 10, 12, 10, 2, 3, 4, 5, 9, 16, 15, 11, 3, 4, 6, 10, 12, 20, 19, 14, 4, 6, 10, 12, 15, 19, 21, 17, 9, 12, 14, 16, 19, 22, 22, 18, 13, 17, 17, 18, 21, 18, 19, 18},
            {2, 1, 1, 2, 3, 5, 6, 7, 1, 1, 1, 2, 3, 7, 7, 6, 1, 1, 2, 3, 5, 7, 8, 7, 1, 2, 2, 3, 6, 10, 10, 7, 2, 2, 4, 7, 8, 13, 12, 9, 3, 4, 6, 8, 10, 13, 14, 11, 6, 8, 9, 10, 12, 15, 15, 12, 9, 11, 11, 12, 14, 12, 12, 12},
            {2, 1, 1, 2, 3, 5, 6, 7, 1, 1, 1, 2, 3, 7, 7, 6, 1, 1, 2, 3, 5, 7, 8, 7, 1, 2, 2, 3, 6, 10, 10, 7, 2, 2, 4, 7, 8, 13, 12, 9, 3, 4, 6, 8, 10, 13, 14, 11, 6, 8, 9, 10, 12, 15, 15, 12, 9, 11, 11, 12, 14, 12, 12, 12},
            {1, 1, 1, 1, 2, 3, 4, 5, 1, 1, 1, 1, 2, 5, 5, 5, 1, 1, 1, 2, 3, 5, 6, 5, 1, 1, 2, 2, 4, 8, 7, 5, 1, 2, 3, 5, 6, 10, 9, 7, 2, 3, 5, 6, 7, 9, 10, 8, 4, 6, 7, 8, 9, 11, 11, 9, 6, 8, 8, 9, 10, 9, 9, 9},
            {1, 1, 1, 1, 1, 2, 3, 3, 1, 1, 1, 1, 1, 3, 3, 3, 1, 1, 1, 1, 2, 3, 4, 3, 1, 1, 1, 1, 3, 5, 5, 3, 1, 1, 2, 3, 4, 6, 6, 4, 1, 2, 3, 4, 5, 6, 7, 5, 3, 4, 4, 5, 6, 7, 7, 6, 4, 5, 5, 6, 7, 6, 6, 6},
            {1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 2, 2, 1, 1, 1, 1, 1, 2, 3, 3, 2, 1, 1, 1, 2, 2, 3, 3, 2, 1, 2, 2, 2, 3, 3, 3, 3, 2, 2, 2, 3, 3, 3, 3, 3}};
    static final int[][] QT_CHROMA = {
            {31, 33, 45, 88, 185, 185, 185, 185, 33, 39, 48, 123, 185, 185, 185, 185, 45, 48, 105, 185, 185, 185, 185, 185, 88, 123, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185, 185},
            {27, 29, 39, 76, 160, 160, 160, 160, 29, 34, 42, 107, 160, 160, 160, 160, 39, 42, 91, 160, 160, 160, 160, 160, 76, 107, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160, 160},
            {22, 24, 32, 63, 133, 133, 133, 133, 24, 28, 34, 88, 133, 133, 133, 133, 32, 34, 75, 133, 133, 133, 133, 133, 63, 88, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133, 133},
            {18, 19, 26, 51, 108, 108, 108, 108, 19, 22, 28, 72, 108, 108, 108, 108, 26, 28, 61, 108, 108, 108, 108, 108, 51, 72, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108, 108},
            {13, 14, 19, 38, 80, 80, 80, 80, 14, 17, 21, 53, 80, 80, 80, 80, 19, 21, 45, 80, 80, 80, 80, 80, 38, 53, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80, 80},
            {9, 10, 13, 26, 55, 55, 55, 55, 10, 11, 14, 37, 55, 55, 55, 55, 13, 14, 31, 55, 55, 55, 55, 55, 26, 37, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55, 55},
            {4, 5, 6, 13, 27, 27, 27, 27, 5, 5, 7, 18, 27, 27, 27, 27, 6, 7, 15, 27, 27, 27, 27, 27, 13, 18, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27, 27},
            {3, 3, 4, 8, 18, 18, 18, 18, 3, 3, 4, 12, 18, 18, 18, 18, 4, 4, 10, 18, 18, 18, 18, 18, 8, 12, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18},
            {2, 2, 3, 7, 15, 15, 15, 15, 2, 3, 4, 10, 15, 15, 15, 15, 3, 4, 8, 15, 15, 15, 15, 15, 7, 10, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15},
            {2, 2, 3, 5, 12, 12, 12, 12, 2, 2, 3, 8, 12, 12, 12, 12, 3, 3, 7, 12, 12, 12, 12, 12, 5, 8, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12, 12},
            {1, 1, 2, 4, 9, 9, 9, 9, 1, 1, 2, 6, 9, 9, 9, 9, 2, 2, 5, 9, 9, 9, 9, 9, 4, 6, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9},
            {1, 1, 1, 2, 6, 6, 6, 6, 1, 1, 1, 4, 6, 6, 6, 6, 1, 1, 3, 6, 6, 6, 6, 6, 2, 4, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6}};

    // Gleitkomma-IDCT: COS[x*8+u] = C(u)/2 * cos((2x+1)uπ/16)
    private static final float[] COS = new float[64];

    static {
        for (int x = 0; x < 8; x++)
            for (int u = 0; u < 8; u++)
                COS[x * 8 + u] = (float) ((u == 0 ? Math.sqrt(0.5) : 1.0) / 2.0 * Math.cos((2 * x + 1) * u * Math.PI / 16));
    }

    // ---------------------------------------------------------------- Zustand
    public int width, height;
    public int[] fb = new int[0];           // ARGB, width*height
    /** Faktor auf die Quantisierungstabellen (zum Kalibrieren; 1 = Tabellen wie sie sind). */
    public float quantGain = 1.0f;

    private final Huffman dcLuma = new Huffman(BITS_DC_LUMA, HUFFVAL_DC), dcChroma = new Huffman(BITS_DC_CHROMA, HUFFVAL_DC);
    private final Huffman acLuma = new Huffman(BITS_AC_LUMA, HUFFVAL_AC_LUMA), acChroma = new Huffman(BITS_AC_CHROMA, HUFFVAL_AC_CHROMA);
    // [0] normale Tabellen, [1] "Advance"-Tabellen (Verfeinerung); je Luma/Chroma
    private final float[][][] qt = new float[2][2][64];
    private final int[][] qtSel = {{-1, -1}, {-1, -1}};
    // YCbCr des aktuellen Bildes (für Verfeinerungsblöcke, die auf das vorhandene Bild addiert werden)
    private int[] py = new int[0], pcb = new int[0], pcr = new int[0];
    private float qtGainLoaded = -1;
    private final int[] prevDc = new int[3];
    private boolean mode420;
    private int mcuX, mcuY;
    private final int[] vqLookup = {0, 1, 2, 3};
    private final int[][] vqBook = {{0x00, 0x80, 0x80}, {0xFF, 0x80, 0x80}, {0x80, 0x80, 0x80}, {0xC0, 0x80, 0x80}};
    private final Bits in = new Bits();
    private final int[] coef = new int[64];
    private final float[] tmp = new float[64];
    private final int[][] yBlk = new int[4][64];
    private final int[] cbBlk = new int[64], crBlk = new int[64];
    // Bereich, der beim letzten decode() geändert wurde (Pixel)
    public int dirtyX0, dirtyY0, dirtyX1, dirtyY1;

    public void setSize(int w, int h) {
        if (w == width && h == height) return;
        width = w;
        height = h;
        fb = new int[w * h];
        java.util.Arrays.fill(fb, 0xFF000000);
        py = new int[w * h];
        pcb = new int[w * h];
        pcr = new int[w * h];
        java.util.Arrays.fill(py, 16);
        java.util.Arrays.fill(pcb, 128);
        java.util.Arrays.fill(pcr, 128);
    }

    private void loadTables(int set, int lumaSel, int chromaSel) {
        if (qtSel[set][0] == lumaSel && qtSel[set][1] == chromaSel && qtGainLoaded == quantGain) return;
        int[] l = QT_LUMA[Math.max(0, Math.min(11, lumaSel))], c = QT_CHROMA[Math.max(0, Math.min(11, chromaSel))];
        for (int i = 0; i < 64; i++) { qt[set][0][i] = l[i] * quantGain; qt[set][1][i] = c[i] * quantGain; }
        qtSel[set][0] = lumaSel;
        qtSel[set][1] = chromaSel;
        qtGainLoaded = quantGain;
    }

    /**
     * Ein Bild dekodieren und in fb schreiben.
     *
     * @param data    komprimierter Bitstrom (32-Bit-Wörter, little-endian)
     * @param len     Länge in Bytes
     * @param tableSel   Quantisierungsstufe (0..11) für normale DCT-Blöcke
     * @param advTableSel Stufe für Verfeinerungsblöcke (Kontrollcode 2/0xA) und Blöcke mit Code 4/0xC
     * @param m420       true = 4:2:0 (MCU 16×16), false = 4:4:4 (MCU 8×8)
     * @return Anzahl dekodierter Blöcke
     */
    public int decode(byte[] data, int len, int tableSel, int advTableSel, boolean m420) {
        loadTables(0, tableSel, tableSel);
        loadTables(1, advTableSel, advTableSel);
        mode420 = m420;
        prevDc[0] = prevDc[1] = prevDc[2] = 0;
        mcuX = mcuY = 0;
        dirtyX0 = dirtyY0 = Integer.MAX_VALUE;
        dirtyX1 = dirtyY1 = 0;
        in.init(data, len);
        int blocks = 0;
        try {
            while (!in.eof()) {
                int flag = in.read(4);
                if (flag == 9) break;                                   // Bildende
                if (flag == 0 || flag == 4 || flag == 8 || flag == 0xC) {
                    if (flag == 8 || flag == 0xC) { mcuX = in.read(8); mcuY = in.read(8); }
                    parseMcu(flag == 4 || flag == 0xC ? 1 : 0, false);
                } else if (flag == 2 || flag == 0xA) {
                    // Verfeinerung (zweiter Durchgang): Differenz mit der Advance-Tabelle auf das vorhandene Bild
                    if (flag == 0xA) { mcuX = in.read(8); mcuY = in.read(8); }
                    parseMcu(1, true);
                } else if ((flag >= 5 && flag <= 7) || flag >= 0xD) {
                    if (flag >= 0xD) { mcuX = in.read(8); mcuY = in.read(8); }
                    parseVq((flag & 7) - 5);
                } else {
                    break;                                              // unbekannt: Rest des Bildes verwerfen
                }
                blocks++;
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            // kaputte Daten: was dekodiert ist, bleibt
        }
        return blocks;
    }

    private int mcuSize() { return mode420 ? 16 : 8; }

    private void advance() {
        int s = mcuSize();
        int wm = (width + s - 1) / s, hm = (height + s - 1) / s;
        if (++mcuX >= wm) { mcuX = 0; if (++mcuY >= hm) mcuY = 0; }
    }

    // ---- VQ: 1..4 Farben je 8×8-Block
    private void parseVq(int codewordSize) {
        for (int i = 0; i < (1 << codewordSize); i++) {
            boolean newColor = in.read(1) != 0;
            int slot = in.read(2);
            if (newColor) { vqBook[slot][0] = in.read(8); vqBook[slot][1] = in.read(8); vqBook[slot][2] = in.read(8); }
            vqLookup[i] = slot;
        }
        int bx = mcuX * 8, by = mcuY * 8;
        add = false;
        for (int i = 0; i < 64; i++) {
            int[] c = vqBook[vqLookup[codewordSize == 0 ? 0 : in.read(codewordSize)]];
            put(bx + (i & 7), by + (i >> 3), c[0], c[1], c[2]);
        }
        mark(bx, by, 8);
        advance();
    }

    // ---- DCT-MCU
    private void parseMcu(int set, boolean residual) {
        float[] ql = qt[set][0], qc = qt[set][1];
        int nY = mode420 ? 4 : 1;
        int off = residual ? 0 : 128;
        for (int b = 0; b < nY; b++) { dataUnit(0, dcLuma, acLuma); idct(ql, yBlk[b], off); }
        dataUnit(1, dcChroma, acChroma); idct(qc, cbBlk, off);
        dataUnit(2, dcChroma, acChroma); idct(qc, crBlk, off);
        add = residual;
        if (mode420) {
            int x0 = mcuX * 16, y0 = mcuY * 16;
            // Reihenfolge der Y-Blöcke: oben links, oben rechts, unten links, unten rechts
            for (int b = 0; b < 4; b++) {
                int ox = (b & 1) * 8, oy = (b >> 1) * 8;
                int[] yb = yBlk[b];
                for (int y = 0; y < 8; y++)
                    for (int x = 0; x < 8; x++) {
                        int ci = ((oy + y) >> 1) * 8 + ((ox + x) >> 1);
                        put(x0 + ox + x, y0 + oy + y, yb[y * 8 + x], cbBlk[ci], crBlk[ci]);
                    }
            }
            mark(x0, y0, 16);
        } else {
            int x0 = mcuX * 8, y0 = mcuY * 8;
            int[] yb = yBlk[0];
            for (int i = 0; i < 64; i++) put(x0 + (i & 7), y0 + (i >> 3), yb[i], cbBlk[i], crBlk[i]);
            mark(x0, y0, 8);
        }
        advance();
    }

    private void dataUnit(int comp, Huffman dc, Huffman ac) {
        java.util.Arrays.fill(coef, 0);
        prevDc[comp] += value(dc.read(in));
        coef[0] = prevDc[comp];
        for (int i = 1; i < 64; ) {
            int x = ac.read(in);
            int run = x >>> 4, size = x & 0xF;
            if (size == 0) {
                if (run == 0) break;            // EOB
                if (run == 0xF) { i += 16; continue; }
            }
            i += run;
            if (i >= 64) break;
            coef[ZIGZAG[i]] = value(size);
            i++;
        }
    }

    private int value(int category) {
        if (category == 0) return 0;
        int v = in.read(1) == 0 ? -(1 << category) + 1 : (1 << (category - 1));
        if (category > 1) v += in.read(category - 1);
        return v;
    }

    // separable Gleitkomma-IDCT; off = 128 für Bildblöcke (Ergebnis 0..255), 0 für Differenzen (ungeklemmt)
    private void idct(float[] q, int[] out, int off) {
        // Zeilen: tmp[v*8+x] = sum_u c(v,u)*q * COS[x,u]
        for (int v = 0; v < 8; v++) {
            boolean any = false;
            for (int u = 0; u < 8; u++) if (coef[v * 8 + u] != 0) { any = true; break; }
            if (!any) { for (int x = 0; x < 8; x++) tmp[v * 8 + x] = 0; continue; }
            for (int x = 0; x < 8; x++) {
                float s = 0;
                for (int u = 0; u < 8; u++) {
                    int c = coef[v * 8 + u];
                    if (c != 0) s += c * q[v * 8 + u] * COS[x * 8 + u];
                }
                tmp[v * 8 + x] = s;
            }
        }
        for (int x = 0; x < 8; x++)
            for (int y = 0; y < 8; y++) {
                float s = 0;
                for (int v = 0; v < 8; v++) s += tmp[v * 8 + x] * COS[y * 8 + v];
                int p = Math.round(s + off);
                out[y * 8 + x] = off == 0 ? p : (p < 0 ? 0 : (p > 255 ? 255 : p));
            }
    }

    private boolean add;   // put() addiert (Verfeinerung) statt zu setzen

    // YCbCr (BT.601, Studio-Bereich wie die AST-Engine / Kelleys Tabellen) -> ARGB
    private void put(int x, int y, int Y, int cb, int cr) {
        if (x >= width || y >= height) return;
        int i = y * width + x;
        if (add) {
            Y = clamp8(py[i] + Y);
            cb = clamp8(pcb[i] + cb);
            cr = clamp8(pcr[i] + cr);
        }
        py[i] = Y;
        pcb[i] = cb;
        pcr[i] = cr;
        float yy = 1.164f * (Y - 16);
        int r = clamp(yy + 1.596f * (cr - 128));
        int g = clamp(yy - 0.392f * (cb - 128) - 0.813f * (cr - 128));
        int b = clamp(yy + 2.017f * (cb - 128));
        fb[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int clamp8(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }

    private static int clamp(float v) {
        int i = Math.round(v);
        return i < 0 ? 0 : (i > 255 ? 255 : i);
    }

    private void mark(int x, int y, int s) {
        if (x < dirtyX0) dirtyX0 = x;
        if (y < dirtyY0) dirtyY0 = y;
        if (x + s > dirtyX1) dirtyX1 = Math.min(width, x + s);
        if (y + s > dirtyY1) dirtyY1 = Math.min(height, y + s);
    }

    // ---------------------------------------------------------------- Bitstrom (32-Bit-Wörter little-endian, MSB zuerst)
    private static final class Bits {
        private byte[] d;
        private int len, pos;
        private long buf;
        private int bits;

        void init(byte[] data, int n) { d = data; len = n; pos = 0; buf = 0; bits = 0; }

        // alle Bits verbraucht?
        boolean eof() { return pos * 8L - bits >= len * 8L; }

        // nach dem Ende mit Nullen auffüllen (der Decoder liest Huffman-Codes immer 16 Bit voraus)
        private void fill() {
            while (bits <= 32) {
                long w = 0;
                if (pos + 3 < len) {
                    w = (d[pos] & 0xFFL) | (d[pos + 1] & 0xFFL) << 8 | (d[pos + 2] & 0xFFL) << 16 | (d[pos + 3] & 0xFFL) << 24;
                } else {
                    for (int i = 0; i < 4 && pos + i < len; i++) w |= (d[pos + i] & 0xFFL) << (8 * i);
                }
                pos += 4;
                buf = (buf << 32) | w;
                bits += 32;
            }
        }

        int peek(int n) {
            if (bits < n) fill();
            return (int) ((buf >>> (bits - n)) & ((1L << n) - 1));
        }

        void skip(int n) {
            if (bits < n) fill();
            bits -= n;
        }

        int read(int n) {
            int v = peek(n);
            bits -= n;
            return v;
        }
    }

    // ---------------------------------------------------------------- Huffman (Nachschlagetabelle über 16 Bit)
    private static final class Huffman {
        final byte[] size = new byte[1 << 16];
        final byte[] val = new byte[1 << 16];

        Huffman(int[] bitsTbl, int[] huffval) {
            int next = 0, idx = 0;
            for (int len = 1; len < 17; len++)
                for (int i = 0; i < bitsTbl[len]; i++) {
                    int n = 1 << (16 - len);
                    for (int j = 0; j < n; j++) { size[next + j] = (byte) len; val[next + j] = (byte) huffval[idx]; }
                    next += n;
                    idx++;
                }
        }

        int read(Bits in) {
            int code = in.peek(16);
            in.skip(size[code]);
            return val[code] & 0xFF;
        }
    }
}
