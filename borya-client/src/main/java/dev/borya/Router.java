package dev.borya;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Поиск пути по блокам клиентского мира (A*). Ноги стоят на блоке (x,y,z), голова на y+1.
 * Умеет ходить, подниматься на 1 блок (прыжок), спускаться до 4 блоков, плыть, обходит лаву и огонь.
 */
final class Router {
    private Router() {}

    private static final int MAX_EXPAND = 2500, RANGE = 40, MAX_DROP = 4;
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private static final class Node {
        final int x, y, z;
        double g, f;
        Node parent;
        boolean closed;
        Node(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
    }

    // ------------------------------------------------------------------ проверки блоков

    static boolean passable(ClientWorld w, int x, int y, int z) {
        if (y < w.getBottomY() || y >= w.getTopY()) return false;
        BlockPos p = new BlockPos(x, y, z);
        BlockState s = w.getBlockState(p);
        if (!s.getCollisionShape(w, p).isEmpty()) return false;
        Block b = s.getBlock();
        return b != Blocks.LAVA && b != Blocks.FIRE && b != Blocks.SOUL_FIRE && b != Blocks.COBWEB
                && b != Blocks.SWEET_BERRY_BUSH && b != Blocks.POWDER_SNOW && b != Blocks.CACTUS;
    }

    static boolean water(ClientWorld w, int x, int y, int z) {
        BlockState s = w.getBlockState(new BlockPos(x, y, z));
        return !s.getFluidState().isEmpty() && s.getBlock() != Blocks.LAVA;
    }

    private static boolean floor(ClientWorld w, int x, int y, int z) {
        if (y < w.getBottomY()) return false;
        BlockPos p = new BlockPos(x, y, z);
        BlockState s = w.getBlockState(p);
        if (s.getCollisionShape(w, p).isEmpty()) return false;
        Block b = s.getBlock();
        return b != Blocks.MAGMA_BLOCK && b != Blocks.CAMPFIRE && b != Blocks.SOUL_CAMPFIRE && b != Blocks.CACTUS;
    }

    /** Можно ли стоять ногами в клетке (x,y,z). */
    static boolean standable(ClientWorld w, int x, int y, int z) {
        if (!passable(w, x, y, z) || !passable(w, x, y + 1, z)) return false;
        return floor(w, x, y - 1, z) || water(w, x, y, z);
    }

    /** Ближайшая подходящая клетка в столбце (x,z): ищем вниз от y. */
    static BlockPos ground(ClientWorld w, int x, int y, int z) {
        for (int dy = 0; dy <= 6; dy++) {
            if (standable(w, x, y - dy, z)) return new BlockPos(x, y - dy, z);
        }
        return null;
    }

    // ------------------------------------------------------------------ A*

    private static double h(int x, int y, int z, int gx, int gy, int gz) {
        double dx = Math.abs(x - gx), dz = Math.abs(z - gz);
        return Math.max(dx, dz) + 0.414 * Math.min(dx, dz) + Math.abs(y - gy) * 0.5;
    }

    /** Путь от from к to; если до цели не дойти, то к ближайшей достижимой точке. null = пути нет. */
    static List<BlockPos> find(ClientWorld w, BlockPos from, BlockPos to) {
        BlockPos s = ground(w, from.getX(), from.getY(), from.getZ());
        BlockPos g = ground(w, to.getX(), to.getY(), to.getZ());
        if (s == null || g == null) return null;
        int sx = s.getX(), sy = s.getY(), sz = s.getZ(), gx = g.getX(), gy = g.getY(), gz = g.getZ();

        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble((Node n) -> n.f));
        Map<Long, Node> all = new HashMap<>();
        Node start = new Node(sx, sy, sz);
        start.f = h(sx, sy, sz, gx, gy, gz);
        open.add(start);
        all.put(BlockPos.asLong(sx, sy, sz), start);
        Node best = start;
        double bestH = start.f;
        int expanded = 0;

        while (!open.isEmpty() && expanded < MAX_EXPAND) {
            Node n = open.poll();
            if (n.closed) continue;
            n.closed = true;
            expanded++;
            if (n.x == gx && n.y == gy && n.z == gz) return build(n);
            double hh = h(n.x, n.y, n.z, gx, gy, gz);
            if (hh < bestH) { bestH = hh; best = n; }

            for (int i = 0; i < DIRS.length; i++) {
                int nx = n.x + DIRS[i][0], nz = n.z + DIRS[i][1];
                if (Math.abs(nx - sx) > RANGE || Math.abs(nz - sz) > RANGE) continue;
                boolean diag = i >= 4;
                if (diag) {
                    int dx = DIRS[i][0], dz = DIRS[i][1];
                    if (!passable(w, n.x + dx, n.y, n.z) || !passable(w, n.x + dx, n.y + 1, n.z)
                            || !passable(w, n.x, n.y, n.z + dz) || !passable(w, n.x, n.y + 1, n.z + dz)) continue;
                    if (standable(w, nx, n.y, nz)) relax(open, all, n, nx, n.y, nz, 1.414 + (water(w, nx, n.y, nz) ? 1.0 : 0), gx, gy, gz);
                    continue;
                }
                // ровно
                if (standable(w, nx, n.y, nz)) {
                    relax(open, all, n, nx, n.y, nz, 1.0 + (water(w, nx, n.y, nz) ? 1.0 : 0), gx, gy, gz);
                    continue;
                }
                // вверх на 1 блок (прыжок)
                if (passable(w, n.x, n.y + 2, n.z) && standable(w, nx, n.y + 1, nz)) {
                    relax(open, all, n, nx, n.y + 1, nz, 1.7, gx, gy, gz);
                    continue;
                }
                // вниз
                if (passable(w, nx, n.y, nz) && passable(w, nx, n.y + 1, nz)) {
                    for (int d = 1; d <= MAX_DROP; d++) {
                        if (standable(w, nx, n.y - d, nz)) {
                            relax(open, all, n, nx, n.y - d, nz, 1.0 + 0.4 * d, gx, gy, gz);
                            break;
                        }
                        if (!passable(w, nx, n.y - d, nz)) break;
                    }
                }
            }
        }
        return best == start ? null : build(best);
    }

    private static void relax(PriorityQueue<Node> open, Map<Long, Node> all, Node from, int x, int y, int z,
                              double cost, int gx, int gy, int gz) {
        long key = BlockPos.asLong(x, y, z);
        Node ex = all.get(key);
        double g = from.g + cost;
        if (ex == null) {
            ex = new Node(x, y, z);
            ex.g = g;
            ex.parent = from;
            ex.f = g + h(x, y, z, gx, gy, gz);
            all.put(key, ex);
            open.add(ex);
        } else if (!ex.closed && g < ex.g) {
            Node copy = new Node(x, y, z);
            copy.g = g;
            copy.parent = from;
            copy.f = g + h(x, y, z, gx, gy, gz);
            all.put(key, copy);
            open.add(copy);
        }
    }

    private static List<BlockPos> build(Node end) {
        ArrayList<BlockPos> out = new ArrayList<>();
        for (Node n = end; n != null; n = n.parent) out.add(new BlockPos(n.x, n.y, n.z));
        Collections.reverse(out);
        if (!out.isEmpty()) out.remove(0);   // клетка, где стоим сейчас
        return out;
    }
}
