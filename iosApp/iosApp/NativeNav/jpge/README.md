jpge.h / jpge.cpp: JPEG encoder by Richard Geldreich, https://github.com/richgel999/jpeg-compressor
(master, fetched 2026-12-22). Public domain or Apache-2.0 (see the file headers). Only change: the
`<malloc.h>` include is skipped on Apple platforms.

Used by JpgeBridge.mm: baseline 4:2:0 JPEG with Huffman tables optimised per frame (two passes). At the
same size this gives about 4 quality points more than ImageIO's fixed standard tables (PC test on a dash
frame: 8 KB = quality 25 instead of 21).
