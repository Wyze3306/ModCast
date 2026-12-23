package modcast.bedrock;

/** Windows draws the mouse separately, so it is missing from the captured image: we put it back in menus. */
public final class Cursor {
    private static final String[] F = {
        "#...........", "##..........", "#o#.........", "#oo#........", "#ooo#.......", "#oooo#......", "#ooooo#.....", "#oooooo#....",
        "#ooooooo#...", "#oooooooo#..", "#ooooo#####.", "#oo#oo#.....", "#o#.#oo#....", "##..#oo#....", "#....#oo#...", ".....##....."};

    public static void draw(int[] image, int l, int h, int cx, int cy) {
        for (int y = 0; y < F.length; y++) for (int x = 0; x < F[y].length(); x++) {
            char c = F[y].charAt(x);
            int px = cx + x, py = cy + y;
            if (c != '.' && px >= 0 && py >= 0 && px < l && py < h) image[py * l + px] = c == '#' ? 0xFF000000 : 0xFFFFFFFF;
        }
    }
}
