#!/usr/bin/env python3
"""Prints `part paint-arm` for sprites.txt: the paint pose's forearm, hand, brush and stroke,
with its frames (a Godot project's plan, 2026-11-29; docs/PIXEL-PEOPLE.md, The painter). It places each
piece from the hand's x, whether the brush is lifted and the stroke's length, so every step is
exactly one cell, and writes each frame as only what changed. To change the loop, edit SEQ,
run it, and paste its output over the part in sprites.txt:

    python3 -I tools/pixelpeople/paint_frames.py

The part covers x 2..13, y 12..17 of the pose ('.' shows the easel and body beneath), and
frame 0 must stay the still drawing (PixelAnimationTest checks both)."""
X0, Y0, W, H = 2, 12, 12, 6

def grid(h, lifted, stroke):
    g = [["."] * W for _ in range(H)]
    def put(x, y, ch):
        if X0 <= x < X0 + W and Y0 <= y < Y0 + H:
            g[y - Y0][x - X0] = ch
    d = 1 if lifted else 0
    for x in range(2, 2 + stroke):          # the stroke stays on the canvas
        put(x, 13, "R")
    for x in range(h, 14):                  # the forearm's top outline
        put(x, 14 - d, "k")
    for x in range(h + 2, 14):              # the sleeve and its lower outline
        put(x, 15 - d, "T")
        put(x, 16 - d, "k")
    for y in (15 - d, 16 - d):              # the hand, outlined left and below
        put(h - 1, y, "k")
        put(h, y, "S")
        put(h + 1, y, "S")
    put(h, 17 - d, "k")
    put(h + 1, 17 - d, "k")
    put(h - 1, 14 - d, "N")                 # the brush: handle, then ferrule
    put(h - 2, 13 - d, "g")
    return ["".join(r) for r in g]

# (hand x, lifted, stroke length): frame 0 is the still (stroke 4).
SEQ = [(8, 0, 4), (9, 0, 5), (10, 0, 6), (11, 0, 7), (11, 0, 7), (11, 0, 7),
       (11, 1, 7), (5, 1, 0), (5, 1, 0), (5, 0, 1), (6, 0, 2), (7, 0, 3)]
grids = [grid(*s) for s in SEQ]

def diff(prev, cur):
    return ["".join("_" if a == b else ("." if b == "." else b) for a, b in zip(p, c)) for p, c in zip(prev, cur)]

out = ["part paint-arm", "fps 4", "grid base 0 0"] + grids[0] + [""]
for prev, cur in zip(grids, grids[1:]):
    out += ["frame"] + diff(prev, cur) + [""]
print("\n".join(out))
