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

import com.github.liliumsoftware.optimization.domain.Bin;
import com.github.liliumsoftware.optimization.support.TestBin;
import com.github.liliumsoftware.optimization.support.TestContainer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Differential tests for the row scan of {@link BinPacking#pack}: it ends a row's scan as soon as the row has less
 * length or width left than the shortest side of any bin, and starts it behind the bins already placed. Both are pure
 * shortcuts, so every placement must be exactly what the plain scan over all bins produces; {@link #referencePack} is
 * that plain scan, kept here as the oracle. A call-counting guard pins that the shortcuts are in effect, without
 * measuring time.
 */
class BinPackingDifferentialTest {

    private static final int[] STACK_COUNTS = {0, 1, 1, 2, 3, Integer.MAX_VALUE, Integer.MAX_VALUE};

    /**
     * The pack loop as it was before the shortcuts: every row examines every bin.
     */
    private static List<Position<TestBin>> referencePack(TestContainer container, List<TestBin> input) {
        List<TestBin> bins = input.stream()
                .filter(b -> b.getLength() > 0 && b.getWidth() > 0 && b.getHeight() > 0)
                .sorted(Comparator.comparingLong((TestBin o) -> o.getArea()).reversed())
                .toList();
        List<Position<TestBin>> positions = new ArrayList<>();
        if (bins.isEmpty()) {
            return positions;
        }
        boolean[] placed = new boolean[bins.size()];
        int deltaWidth = container.getWidth();
        int deltaHeight = 0;
        int ybl = 0;
        int level = 1;
        int maxHeight = 0;
        int count = 0;
        while (true) {
            int cutWidth = 0;
            int deltaLength = container.getLength();
            int xbl = 0;
            int placedBefore = positions.size();

            for (int k = 0; k < bins.size(); k++) {
                if (placed[k]) {
                    continue;
                }
                TestBin bin = bins.get(k);
                if (level > bin.getStackCount()) {
                    continue;
                }
                if (bin.getHeight() > container.getHeight() - deltaHeight) {
                    continue;
                }
                boolean fitsUnrotated = deltaLength >= bin.getLength() && deltaWidth >= bin.getWidth()
                        && (cutWidth == 0 || cutWidth >= bin.getWidth());
                boolean fitsRotated = deltaLength >= bin.getWidth() && deltaWidth >= bin.getLength()
                        && (cutWidth == 0 || cutWidth >= bin.getLength());
                if (fitsUnrotated) {
                    cutWidth = Math.max(cutWidth, bin.getWidth());
                    positions.add(new Position<>(bin, xbl, ybl, level, false));
                    placed[k] = true;
                    xbl += bin.getLength();
                    deltaLength -= bin.getLength();
                    maxHeight = Math.max(maxHeight, bin.getHeight());
                } else if (fitsRotated) {
                    cutWidth = Math.max(cutWidth, bin.getLength());
                    positions.add(new Position<>(bin, xbl, ybl, level, true));
                    placed[k] = true;
                    xbl += bin.getWidth();
                    deltaLength -= bin.getWidth();
                    maxHeight = Math.max(maxHeight, bin.getHeight());
                }
            }
            if (positions.size() == placedBefore) {
                if (positions.size() == count || deltaHeight >= container.getHeight()) {
                    break;
                }
                level++;
                deltaWidth = container.getWidth();
                ybl = 0;
                deltaHeight += maxHeight;
                maxHeight = 0;
                count = positions.size();
            }
            deltaWidth -= cutWidth;
            ybl += cutWidth;
        }
        return positions;
    }

    /**
     * Each placement as text, naming the bin by its position in {@code input}: two placements of equal bins must not
     * be interchangeable.
     */
    private static List<String> describe(List<TestBin> input, List<Position<TestBin>> positions) {
        Map<TestBin, Integer> indexes = new IdentityHashMap<>();
        for (int i = 0; i < input.size(); i++) {
            indexes.put(input.get(i), i);
        }
        return positions.stream().map(p -> "bin " + indexes.get(p.bin()) + " at " + p.xbl() + "," + p.ybl()
                + " level " + p.level() + (p.rotate() ? " rotated" : "")).toList();
    }

    /**
     * A dimension from a mix of ranges: mostly up to {@code usual}, sometimes tiny, sometimes not positive, rarely
     * beyond every container.
     */
    private static int dimension(Random random, int usual) {
        int kind = random.nextInt(40);
        if (kind == 0) {
            return 0;
        }
        if (kind == 1) {
            return -1 - random.nextInt(3);
        }
        if (kind == 2) {
            return Integer.MAX_VALUE - random.nextInt(2);
        }
        return kind < 12 ? 1 + random.nextInt(2) : 1 + random.nextInt(usual);
    }

    private static TestContainer container(Random random) {
        int kind = random.nextInt(10);
        if (kind == 0) {
            return new TestContainer(random.nextInt(5) - 1, random.nextInt(5) - 1, random.nextInt(5) - 1);
        }
        if (kind < 4) {
            return new TestContainer(1 + random.nextInt(8), 1 + random.nextInt(8), 1 + random.nextInt(8));
        }
        if (kind < 8) {
            return new TestContainer(5 + random.nextInt(40), 5 + random.nextInt(40), 1 + random.nextInt(30));
        }
        return new TestContainer(100 + random.nextInt(900), 100 + random.nextInt(900), 1 + random.nextInt(300));
    }

    /**
     * Bins drawn from a small palette of sizes, so equal bins and equal areas (ties of the sort) are frequent.
     */
    private static List<TestBin> bins(Random random, int count, int usual) {
        List<TestBin> palette = new ArrayList<>();
        int sizes = 1 + random.nextInt(6);
        for (int i = 0; i < sizes; i++) {
            palette.add(new TestBin("size" + i, dimension(random, usual), dimension(random, usual),
                    dimension(random, usual), STACK_COUNTS[random.nextInt(STACK_COUNTS.length)]));
        }
        List<TestBin> bins = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            bins.add(palette.get(random.nextInt(sizes)).copy());
        }
        return bins;
    }

    private static List<TestBin> copies(TestBin bin, int count) {
        List<TestBin> copies = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            TestBin copy = bin.copy();
            copy.setIndex(i);
            copies.add(copy);
        }
        return copies;
    }

    @Test
    void packPlacesEveryBinExactlyWhereThePlainScanDoes() {
        Random random = new Random(20261119);
        int withUnplacedBins = 0;
        int withRotation = 0;
        int withUpperLevels = 0;
        int withSeveralRows = 0;
        for (int trial = 0; trial < 3_000; trial++) {
            TestContainer container = container(random);
            int usual = 1 + random.nextInt(Math.max(2, Math.max(container.length(), container.width()) / 2));
            List<TestBin> bins = bins(random, trial % 40 == 0 ? 300 + random.nextInt(300) : random.nextInt(60), usual);
            List<TestBin> before = List.copyOf(bins);

            List<Position<TestBin>> expected = referencePack(container, bins);
            List<Position<TestBin>> actual = new BinPacking<TestContainer, TestBin>(container).pack(bins);

            int failing = trial;
            assertThat(describe(bins, actual)).as(() -> "trial " + failing + ": " + bins + " into " + container)
                    .isEqualTo(describe(bins, expected));
            assertThat(bins).as("the input list is not modified").isEqualTo(before);
            withUnplacedBins += expected.size() < bins.size() && !expected.isEmpty() ? 1 : 0;
            withRotation += expected.stream().anyMatch(Position::rotate) ? 1 : 0;
            withUpperLevels += expected.stream().anyMatch(p -> p.level() > 1) ? 1 : 0;
            withSeveralRows += expected.stream().anyMatch(p -> p.ybl() > 0) ? 1 : 0;
        }
        // the generator must keep reaching the interesting shapes, or the comparison above proves little
        assertThat(withUnplacedBins).as("trials leaving bins out").isGreaterThan(300);
        assertThat(withRotation).as("trials with a rotated bin").isGreaterThan(300);
        assertThat(withUpperLevels).as("trials with an upper level").isGreaterThan(300);
        assertThat(withSeveralRows).as("trials with several rows").isGreaterThan(300);
    }

    @Test
    void packOfManySmallBinsAmongAFewLargeOnesMatchesThePlainScan() {
        // The shape the shortcuts are for: rows fill up long before the bin list ends, and the bins placed so far form
        // a long prefix of the sorted list.
        Random random = new Random(8);
        for (int trial = 0; trial < 30; trial++) {
            TestContainer container = new TestContainer(20 + random.nextInt(80), 20 + random.nextInt(80),
                    1 + random.nextInt(6));
            List<TestBin> bins = new ArrayList<>();
            int count = 500 + random.nextInt(1_500);
            for (int i = 0; i < count; i++) {
                boolean large = random.nextInt(50) == 0;
                bins.add(new TestBin("b", large ? 5 + random.nextInt(30) : 1 + random.nextInt(3),
                        large ? 5 + random.nextInt(30) : 1 + random.nextInt(3), 1 + random.nextInt(2),
                        1 + random.nextInt(4)));
            }

            List<Position<TestBin>> expected = referencePack(container, bins);
            List<Position<TestBin>> actual = new BinPacking<TestContainer, TestBin>(container).pack(bins);

            assertThat(describe(bins, actual)).as("trial %s into %s", trial, container)
                    .isEqualTo(describe(bins, expected));
        }
    }

    @Test
    void getCountEqualsCountingUpWithThePlainScan() {
        Random random = new Random(5);
        int positive = 0;
        for (int trial = 0; trial < 300; trial++) {
            TestContainer container = new TestContainer(random.nextInt(10), random.nextInt(10), random.nextInt(10));
            TestBin bin = new TestBin("b" + trial, dimension(random, 5), dimension(random, 5), dimension(random, 4),
                    STACK_COUNTS[random.nextInt(STACK_COUNTS.length)]);
            int expected = 0;
            while (referencePack(container, copies(bin, expected + 1)).size() == expected + 1) {
                expected++;
            }

            int actual = new BinPacking<TestContainer, TestBin>(container).getCount(bin);

            assertThat(actual).as("%s (stack count %s) in %s", bin, bin.getStackCount(), container)
                    .isEqualTo(expected);
            positive += expected > 1 ? 1 : 0;
        }
        assertThat(positive).as("trials in which several copies fit").isGreaterThan(50);
    }

    @Test
    void packingManyIdenticalBinsReadsEachBinABoundedNumberOfTimes() {
        // 20 000 unit bins fill the 200 x 100 floor in 100 rows of 200. A scan that examines every unplaced bin in
        // every row made 1 149 898 getLength calls (57 per bin) and 1 010 000 getStackCount calls (50 per bin); with
        // the shortcuts it is 179 898 (9 per bin) and 20 000 (1 per bin). The bounds leave room for a few more reads
        // per bin, not for a scan per row.
        int binCount = 20_000;
        AtomicLong lengthReads = new AtomicLong();
        AtomicLong stackCountReads = new AtomicLong();
        List<CountingBin> bins = new ArrayList<>(binCount);
        for (int i = 0; i < binCount; i++) {
            bins.add(new CountingBin(lengthReads, stackCountReads));
        }

        List<Position<CountingBin>> positions = new BinPacking<TestContainer, CountingBin>(
                new TestContainer(200, 100, 1)).pack(bins);

        assertThat(positions).hasSize(binCount);
        assertThat(positions.getLast().xbl()).isEqualTo(199);
        assertThat(positions.getLast().ybl()).isEqualTo(99);
        assertThat(lengthReads.get()).as("getLength calls for %s bins", binCount).isLessThan(20L * binCount);
        assertThat(stackCountReads.get()).as("getStackCount calls for %s bins", binCount).isLessThan(5L * binCount);
    }

    /**
     * A 1 x 1 x 1 bin that counts how often its length and its stack count are read.
     */
    private static final class CountingBin implements Bin<CountingBin> {

        private final AtomicLong lengthReads;
        private final AtomicLong stackCountReads;

        private CountingBin(AtomicLong lengthReads, AtomicLong stackCountReads) {
            this.lengthReads = lengthReads;
            this.stackCountReads = stackCountReads;
        }

        @Override
        public int getLength() {
            lengthReads.incrementAndGet();
            return 1;
        }

        @Override
        public int getWidth() {
            return 1;
        }

        @Override
        public int getHeight() {
            return 1;
        }

        @Override
        public int getStackCount() {
            stackCountReads.incrementAndGet();
            return 1;
        }

        @Override
        public CountingBin copy() {
            return new CountingBin(lengthReads, stackCountReads);
        }

    }

}
