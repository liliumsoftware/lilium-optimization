/*
 * Copyright the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.github.liliumsoftware.optimization.packing;

import com.github.liliumsoftware.optimization.support.TestBin;
import com.github.liliumsoftware.optimization.support.TestContainer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Seeded property checks of the shelf heuristic plus the edge cases behind them: {@code getCount} (found by doubling)
 * equals the count found by packing 1, 2, 3, … copies until one is left out; every placement lies inside the container
 * footprint (with the rotated dimensions when rotated), on a level its bin may occupy, and never overlaps another
 * placement on the same level; the levels are numbered without gaps and their cumulative heights (the tallest bin of
 * each level) stay within the container height; the packing is maximal in the heuristic's own sense (no bin left out
 * could open one more level), so returning nothing is only accepted when nothing fits; an over-tall bin cannot
 * overflow the height check; and the unrotated orientation wins whenever both fit.
 */
class BinPackingPropertyTest {

    private static BinPacking<TestContainer, TestBin> packer(int length, int width, int height) {
        return new BinPacking<>(new TestContainer(length, width, height));
    }

    private static List<TestBin> copies(TestBin bin, int count) {
        List<TestBin> copies = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            TestBin copy = bin.copy();
            copy.setIndex(i);
            copies.add(copy);
        }
        return copies;
    }

    /**
     * The count by its definition: the largest k such that k copies can all be placed (stops at the first failure).
     */
    private static int linearCount(BinPacking<TestContainer, TestBin> packer, TestBin bin) {
        int k = 0;
        while (packer.isValid(copies(bin, k + 1))) {
            k++;
        }
        return k;
    }

    private static int footprintLength(Position<TestBin> p) {
        return p.rotate() ? p.bin().getWidth() : p.bin().getLength();
    }

    private static int footprintWidth(Position<TestBin> p) {
        return p.rotate() ? p.bin().getLength() : p.bin().getWidth();
    }

    /**
     * Checks the vertical layout of one packing and returns the height its levels use: levels are numbered 1, 2, …
     * without a gap, the offset of a level is the sum of the tallest bin of every level below it (as {@link Position}
     * documents), and every bin ends at or below the container height.
     */
    private static int assertLevelsStackWithinTheHeight(List<Position<TestBin>> positions, TestContainer container,
            int trial) {
        int levels = positions.stream().mapToInt(Position::level).max().orElse(0);
        int offset = 0;
        for (int level = 1; level <= levels; level++) {
            int tallest = 0;
            for (Position<TestBin> p : positions) {
                if (p.level() != level) {
                    continue;
                }
                assertThat(offset + (long) p.bin().getHeight()).as("trial %d: top of %s on a level starting at %d",
                        trial, p, offset).isLessThanOrEqualTo(container.height());
                tallest = Math.max(tallest, p.bin().getHeight());
            }
            assertThat(tallest).as("trial %d: level %d of %d holds a bin", trial, level, levels).isPositive();
            offset += tallest;
        }
        assertThat(offset).as("trial %d: cumulative level heights", trial).isLessThanOrEqualTo(container.height());
        return offset;
    }

    /**
     * Whether {@code bin} could be the first bin of a fresh level whose floor is free: the heuristic stops only when
     * an empty level takes no bin, so no bin left out may satisfy this for the level above the last one used.
     */
    private static boolean couldOpenLevel(TestBin bin, TestContainer container, int level, int offset) {
        boolean unrotated = bin.getLength() <= container.length() && bin.getWidth() <= container.width();
        boolean rotated = bin.getWidth() <= container.length() && bin.getLength() <= container.width();
        return (unrotated || rotated) && bin.getStackCount() >= level
                && bin.getHeight() <= container.height() - offset;
    }

    @Test
    void getCountEqualsTheLinearReferenceOverRandomInputs() {
        Random random = new Random(42);
        for (int trial = 0; trial < 300; trial++) {
            TestContainer container = new TestContainer(5 + random.nextInt(36), 5 + random.nextInt(36),
                    5 + random.nextInt(36));
            TestBin bin = new TestBin("b" + trial, 3 + random.nextInt(18), 3 + random.nextInt(18),
                    2 + random.nextInt(20), 1 + random.nextInt(4));
            BinPacking<TestContainer, TestBin> packer = new BinPacking<>(container);

            assertThat(packer.getCount(bin)).as("%s in %s", bin, container).isEqualTo(linearCount(packer, bin));
        }
    }

    @Test
    void placementsStayInsideTheFootprintAndNeverOverlapOnALevel() {
        Random random = new Random(7);
        int placedTotal = 0;
        int leftOutTotal = 0;
        int rotatedTotal = 0;
        int upperLevelTotal = 0;
        for (int trial = 0; trial < 300; trial++) {
            TestContainer container = new TestContainer(10 + random.nextInt(60), 10 + random.nextInt(60),
                    10 + random.nextInt(40));
            List<TestBin> bins = new ArrayList<>();
            int count = 1 + random.nextInt(25);
            for (int i = 0; i < count; i++) {
                bins.add(new TestBin("b" + i, 1 + random.nextInt(40), 1 + random.nextInt(40), 1 + random.nextInt(25),
                        1 + random.nextInt(3)));
            }

            List<Position<TestBin>> positions = new BinPacking<TestContainer, TestBin>(container).pack(bins);

            Set<TestBin> placed = Collections.newSetFromMap(new IdentityHashMap<>());
            positions.forEach(p -> placed.add(p.bin()));
            assertThat(placed).as("trial %d: each bin placed at most once", trial).hasSameSizeAs(positions);
            assertThat(bins).as("trial %d: only the caller's own bins are placed", trial).containsAll(placed);
            int usedHeight = assertLevelsStackWithinTheHeight(positions, container, trial);
            int nextLevel = positions.stream().mapToInt(Position::level).max().orElse(0) + 1;
            for (TestBin bin : bins) {
                if (!placed.contains(bin)) {
                    // In particular an empty result is only accepted when no bin fits the empty container.
                    assertThat(couldOpenLevel(bin, container, nextLevel, usedHeight))
                            .as("trial %d: %s was left out although it fits an empty level %d starting at %d of %s",
                                    trial, bin, nextLevel, usedHeight, container).isFalse();
                    leftOutTotal++;
                }
            }
            placedTotal += positions.size();
            rotatedTotal += (int) positions.stream().filter(Position::rotate).count();
            upperLevelTotal += (int) positions.stream().filter(p -> p.level() > 1).count();
            for (Position<TestBin> p : positions) {
                assertThat(p.xbl()).as("trial %d: %s", trial, p).isNotNegative();
                assertThat(p.ybl()).as("trial %d: %s", trial, p).isNotNegative();
                assertThat(p.xbl() + footprintLength(p)).as("trial %d: %s", trial, p)
                        .isLessThanOrEqualTo(container.length());
                assertThat(p.ybl() + footprintWidth(p)).as("trial %d: %s", trial, p)
                        .isLessThanOrEqualTo(container.width());
                assertThat(p.level()).as("trial %d: %s", trial, p).isBetween(1, p.bin().getStackCount());
            }
            for (int i = 0; i < positions.size(); i++) {
                for (int j = i + 1; j < positions.size(); j++) {
                    Position<TestBin> p = positions.get(i);
                    Position<TestBin> q = positions.get(j);
                    if (p.level() != q.level()) {
                        continue;
                    }
                    boolean apart = p.xbl() + footprintLength(p) <= q.xbl() || q.xbl() + footprintLength(q) <= p.xbl()
                            || p.ybl() + footprintWidth(p) <= q.ybl() || q.ybl() + footprintWidth(q) <= p.ybl();
                    assertThat(apart).as("trial %d: %s overlaps %s", trial, p, q).isTrue();
                }
            }
        }
        // The sweep is only worth something if it exercises every case (measured: 1437 placed, 2483 left out, 500
        // rotated, 395 above the floor level); a packer that placed nothing would not get here anyway.
        assertThat(placedTotal).as("bins placed over the sweep").isGreaterThan(1000);
        assertThat(leftOutTotal).as("bins left out over the sweep").isGreaterThan(1000);
        assertThat(rotatedTotal).as("rotated placements over the sweep").isGreaterThan(100);
        assertThat(upperLevelTotal).as("placements above the floor level over the sweep").isGreaterThan(100);
    }

    @Test
    void aBinTallerThanTheIntRangeCanStackNeverOverflowsTheHeightCheck() {
        // A fills the 10 x 10 footprint at height 5; on level 2, B (1 x 1 x Integer.MAX_VALUE) would need
        // 5 + MAX_VALUE, which wraps negative in int arithmetic and used to pass the "fits" check.
        TestBin a = new TestBin("A", 10, 10, 5, 1);
        TestBin b = new TestBin("B", 1, 1, Integer.MAX_VALUE, 2);
        BinPacking<TestContainer, TestBin> packer = packer(10, 10, 10);

        assertThat(packer.isValid(List.of(a, b))).isFalse();
        assertThat(packer.pack(List.of(a, b))).extracting(Position::bin).containsExactly(a);
        assertThat(packer.getCount(b)).isZero();
    }

    @Test
    void aBinWithANonPositiveDimensionCountsZero() {
        BinPacking<TestContainer, TestBin> packer = packer(10, 10, 10);

        assertThat(packer.getCount(new TestBin("l", 0, 5, 5))).isZero();
        assertThat(packer.getCount(new TestBin("w", 5, -1, 5))).isZero();
        assertThat(packer.getCount(new TestBin("h", 5, 5, 0))).isZero();
        // one bad bin among good ones is skipped; the good ones are still packed
        TestBin ok = new TestBin("ok", 5, 5, 5);
        assertThat(packer.pack(List.of(ok, new TestBin("h", 5, 5, -3)))).extracting(Position::bin).containsExactly(ok);
    }

    @Test
    void theUnrotatedOrientationIsUsedWhenBothFit() {
        // 4 x 6 fits a 10 x 10 container either way round; it must not be rotated.
        TestBin bin = new TestBin("b", 4, 6, 5);

        assertThat(packer(10, 10, 10).pack(List.of(bin)))
                .extracting(Position::xbl, Position::ybl, Position::level, Position::rotate)
                .containsExactly(tuple(0, 0, 1, false));
    }

    @Test
    void aRotatedBinIsStillBoundByTheRowsCutWidth() {
        // The first bin (8 x 3) sets the row's cut width to 3. The second (5 x 4) fits neither way within that row:
        // unrotated it is 4 wide, rotated 5 wide, both > 3; so it opens the next row at y 3, unrotated.
        TestBin first = new TestBin("first", 8, 3, 5);
        TestBin second = new TestBin("second", 5, 4, 5);

        assertThat(packer(20, 10, 5).pack(List.of(first, second)))
                .extracting(Position::bin, Position::xbl, Position::ybl, Position::rotate)
                .containsExactly(tuple(first, 0, 0, false), tuple(second, 0, 3, false));
    }

    @Test
    void getCountNumbersTheCopiesItPacksAndLeavesTheBinAlone() {
        // 2 x 2 footprints in a 4 x 4 x 3 container, height 1, stackable 3 high: 4 per level x 3 levels = 12.
        TestBin bin = new TestBin("u", 2, 2, 1, 3);
        BinPacking<TestContainer, TestBin> packer = packer(4, 4, 3);

        assertThat(packer.getCount(bin)).isEqualTo(12);
        assertThat(bin.getIndex()).as("the probe bin itself is not renumbered").isZero();
        assertThat(packer.pack(copies(bin, 12))).extracting(Position::level).containsOnly(1, 2, 3);
    }

}
