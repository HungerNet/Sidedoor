package com.ifamishedx.sidedoor.client;

/** Colors and shapes of the console window. */
final class Draw {

    static final int PANEL = 0xF60F1217;
    static final int BAR = 0xFF171B22;
    static final int SIDE = 0xFF13161C;
    static final int FIELD = 0xFF0B0D11;
    static final int LINE = 0xFF272D37;
    static final int HOVER = 0x18FFFFFF;
    static final int TEXT = 0xFFE6EDF3;
    static final int SOFT = 0xFFB4BDC8;
    static final int DIM = 0xFF7D8794;
    static final int FAINT = 0xFF525B67;
    static final int GREEN = 0xFF56D364;
    static final int AMBER = 0xFFE3B341;
    static final int RED = 0xFFFF7B72;
    static final int BLUE = 0xFF79C0FF;

    static final String[] CLOSE = {"#...#", ".#.#.", "..#..", ".#.#.", "#...#"};
    static final String[] GEAR = {"...#...", ".#####.", ".##.##.", "##...##", ".##.##.", ".#####.", "...#..."};
    static final String[] TRASH = {"..###..", "#######", ".......", ".#####.", ".#.#.#.", ".#.#.#.", ".#####."};
    static final String[] SEARCH = {".###...", "#...#..", "#...#..", "#...#..", ".####..", ".....#.", "......#"};
    static final String[] CHEVRON = {"#...", ".#..", "..#.", ".#..", "#..."};
    static final String[] PLAY = {"#...", "##..", "###.", "##..", "#..."};
    static final String[] DOWN = {"..#..", "..#..", "#.#.#", ".###.", "..#.."};
    static final String[] ENTER = {"......#", "..#...#", ".##...#", "#######", ".##....", "..#...."};
    /** The mod's icon, in small. */
    private static final String[] DOOR = {
            "fffffffff", "fwwwwwwgf", "fwtttwwgf", "fwtgtwwgf", "fwtttwwgf", "fwwwwwwgf",
            "fwwwwywgf", "fwddddwgf", "fwddddwgf", "fwddddwgf", "fwwwwwwgf"};

    /** With its corners cut off. */
    static void round(Canvas canvas, int left, int top, int right, int bottom, int color) {
        canvas.fill(left + 1, top, right - 1, top + 1, color);
        canvas.fill(left, top + 1, right, bottom - 1, color);
        canvas.fill(left + 1, bottom - 1, right - 1, bottom, color);
    }

    /** {@link #round} with a border around it. */
    static void box(Canvas canvas, int left, int top, int right, int bottom, int color, int border) {
        round(canvas, left, top, right, bottom, border);
        canvas.fill(left + 1, top + 1, right - 1, bottom - 1, color);
    }

    static void pixels(Canvas canvas, String[] rows, int x, int y, int color) {
        for (int row = 0; row < rows.length; row++) {
            for (int start = 0; start < rows[row].length(); start++) {
                if (rows[row].charAt(start) != '#') continue;
                int end = start;
                while (end < rows[row].length() && rows[row].charAt(end) == '#') end++;
                canvas.fill(x + start, y + row, x + end, y + row + 1, color);
                start = end;
            }
        }
    }

    static void door(Canvas canvas, int x, int y) {
        for (int row = 0; row < DOOR.length; row++) {
            for (int column = 0; column < DOOR[row].length(); column++) {
                canvas.fill(x + column, y + row, x + column + 1, y + row + 1, switch (DOOR[row].charAt(column)) {
                    case 'w' -> 0xFFA8743F;
                    case 'd' -> 0xFF84562A;
                    case 't' -> 0xFF07140B;
                    case 'g' -> 0xFF55FF55;
                    case 'y' -> 0xFFFFD75E;
                    default -> 0xFF4A3018;
                });
            }
        }
    }

    /** {@code color} with its opacity multiplied by {@code factor}. */
    static int fade(int color, double factor) {
        return (int) ((color >>> 24) * Math.max(0, Math.min(1, factor))) << 24 | color & 0xFFFFFF;
    }

    /** Goes up and down between {@code low} and 1, for what is in progress. */
    static double pulse(double low, double seconds, double shift) {
        double phase = System.nanoTime() / 1e9 / seconds + shift;
        return low + (1 - low) * (0.5 + 0.5 * Math.sin(phase * 2 * Math.PI));
    }

    private Draw() {}
}
