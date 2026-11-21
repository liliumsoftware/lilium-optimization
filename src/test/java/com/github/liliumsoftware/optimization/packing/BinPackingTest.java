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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Pins the shelf bin-packing heuristic: edge cases, fit/no-fit, rotation, stacking, and {@code getCount}.
 */
class BinPackingTest {

    private BinPacking<TestContainer, TestBin> packer(int l, int w, int h) {
        return new BinPacking<>(new TestContainer(l, w, h));
    }

    @Test
    void emptyInputPacksNothing() {
        assertThat(packer(100, 100, 100).pack(List.of())).isEmpty();
        assertThat(packer(100, 100, 100).isValid(List.of())).isTrue();
    }

    @Test
    void nonPositiveDimensionsAreRejected() {
        assertThat(packer(100, 100, 100).pack(List.of(new TestBin("z", 0, 10, 10)))).isEmpty();
        assertThat(packer(100, 100, 100).pack(List.of(new TestBin("z", 10, -1, 10)))).isEmpty();
    }

    @Test
    void aBinWithANonPositiveDimensionIsSkippedAndTheOthersArePacked() {
        // The bad bin used to empty the whole result. Now only it is left out: the other two are placed exactly as
        // if it were absent (the larger first at x 0, the smaller after it in the same row), and the batch is still
        // reported as not valid because one bin is unplaced.
        TestBin small = new TestBin("small", 4, 5, 10);
        TestBin large = new TestBin("large", 6, 5, 10);
        BinPacking<TestContainer, TestBin> packer = packer(10, 10, 10);
        for (TestBin bad : List.of(new TestBin("l", 0, 5, 5), new TestBin("w", 5, -1, 5),
                new TestBin("h", 5, 5, 0), new TestBin("all", -1, -1, -1))) {
            List<TestBin> bins = List.of(small, bad, large);

            assertThat(packer.pack(bins)).as(bad.toString())
                    .extracting(Position::bin, Position::xbl, Position::ybl, Position::level, Position::rotate)
                    .containsExactly(tuple(large, 0, 0, 1, false), tuple(small, 6, 0, 1, false));
            assertThat(packer.pack(bins)).isEqualTo(packer.pack(List.of(small, large)));
            assertThat(packer.isValid(bins)).isFalse();
        }
        assertThat(packer.isValid(List.of(small, large))).isTrue();
    }

    @Test
    void singleFittingBinIsPlacedAtOrigin() {
        // The first bin opens the first row of the floor level: x 0, y 0, level 1, and it fits as it is.
        TestBin bin = new TestBin("a", 10, 10, 10);

        assertThat(packer(100, 100, 100).pack(List.of(bin)))
                .extracting(Position::bin, Position::xbl, Position::ybl, Position::level, Position::rotate)
                .containsExactly(tuple(bin, 0, 0, 1, false));
    }

    @Test
    void positionsAreTheBottomLeftCornersOfEachBin() {
        // One row along the length: the larger bin first at x 0, the next one starting where it ends.
        TestBin small = new TestBin("small", 4, 5, 10);
        TestBin large = new TestBin("large", 6, 5, 10);
        assertThat(packer(10, 10, 10).pack(List.of(small, large)))
                .extracting(Position::bin, Position::xbl, Position::ybl)
                .containsExactly(tuple(large, 0, 0), tuple(small, 6, 0));

        // Full-length bins: each opens a new row, and rows stack along the width by the previous row's width.
        TestBin a = new TestBin("a", 10, 3, 10);
        TestBin b = new TestBin("b", 10, 2, 10);
        TestBin c = new TestBin("c", 10, 2, 10);
        assertThat(packer(10, 10, 10).pack(List.of(a, b, c)))
                .extracting(Position::bin, Position::xbl, Position::ybl)
                .containsExactly(tuple(a, 0, 0), tuple(b, 0, 3), tuple(c, 0, 5));
    }

    @Test
    void binLargerThanContainerDoesNotFit() {
        assertThat(packer(10, 10, 10).isValid(List.of(new TestBin("big", 20, 5, 5)))).isFalse();
    }

    @Test
    void binsThatFillOneRowAreAllPlaced() {
        // Equal footprints keep their input order. The row runs along the length from x 0: every 25-long bin starts
        // where the previous one ends (0, 25, 50, 75), all at y 0 on the floor level, none rotated; 4 x 25 uses the
        // whole length of 100, so the one row holds them all.
        TestBin a = new TestBin("a", 25, 40, 10);
        TestBin b = new TestBin("b", 25, 40, 10);
        TestBin c = new TestBin("c", 25, 40, 10);
        TestBin d = new TestBin("d", 25, 40, 10);
        BinPacking<TestContainer, TestBin> packer = packer(100, 40, 10);

        assertThat(packer.isValid(List.of(a, b, c, d))).isTrue();
        assertThat(packer.pack(List.of(a, b, c, d)))
                .extracting(Position::bin, Position::xbl, Position::ybl, Position::level, Position::rotate)
                .containsExactly(tuple(a, 0, 0, 1, false), tuple(b, 25, 0, 1, false), tuple(c, 50, 0, 1, false),
                        tuple(d, 75, 0, 1, false));
        // A fifth one finds no length left in the row, no width left for a second row (40 of 40 used) and no height
        // left for a second level (10 of 10 used).
        assertThat(packer.pack(List.of(a, b, c, d, new TestBin("e", 25, 40, 10)))).extracting(Position::bin)
                .containsExactly(a, b, c, d);
    }

    @Test
    void rotationLetsAnOtherwiseTooLongBinFit() {
        // 40 long > container length 30, but rotating to 40 wide (<= container width 50) fits: placed at the origin
        // with the rotate flag set.
        TestBin r = new TestBin("r", 40, 20, 10);
        BinPacking<TestContainer, TestBin> packer = packer(30, 50, 10);

        assertThat(packer.isValid(List.of(r))).isTrue();
        assertThat(packer.pack(List.of(r)))
                .extracting(Position::bin, Position::xbl, Position::ybl, Position::level, Position::rotate)
                .containsExactly(tuple(r, 0, 0, 1, true));
        // Rotated, r takes its width (20) along the container length and its length (40) along the width. The
        // smaller s (10 x 40) therefore starts at x 20, not at x 40, and fits the row because the row is 40 deep.
        TestBin s = new TestBin("s", 10, 40, 10);
        assertThat(packer.pack(List.of(s, r)))
                .extracting(Position::bin, Position::xbl, Position::ybl, Position::level, Position::rotate)
                .containsExactly(tuple(r, 0, 0, 1, true), tuple(s, 20, 0, 1, false));
    }

    @Test
    void rotationIsTriedWhenTheRowsCutWidthBlocksTheUnrotatedBin() {
        // The first bin sets the row's cut width to 20; r (15 x 30) fits the free space unrotated but is wider than
        // the cut, so it used to be skipped without trying the rotated 30 x 15, which fits beside the first bin.
        BinPacking<TestContainer, TestBin> packer = packer(100, 34, 10);
        TestBin big = new TestBin("big", 60, 20, 10);
        TestBin r = new TestBin("r", 15, 30, 10);

        assertThat(packer.isValid(List.of(big, r))).isTrue();
        assertThat(packer.pack(List.of(big, r)))
                .extracting(Position::bin, Position::xbl, Position::ybl, Position::rotate)
                .containsExactly(tuple(big, 0, 0, false), tuple(r, 60, 0, true));
    }

    @Test
    void equalBinsAreEachPlacedRatherThanCountedOnce() {
        // Placed bins used to be matched by equals, so once one box was placed every equal box counted as placed too.
        BinPacking<TestContainer, Box> packer = new BinPacking<>(new TestContainer(100, 100, 10));
        Box first = new Box(100, 50, 10);
        Box second = new Box(100, 50, 10);

        // Each box is as long as the container, so each takes a row of its own: the first at y 0, the second behind
        // it at y 50, both on the floor level. The placements refer to the caller's two objects, in input order.
        List<Position<Box>> positions = packer.pack(List.of(first, second));
        assertThat(positions).extracting(Position::xbl, Position::ybl, Position::level, Position::rotate)
                .containsExactly(tuple(0, 0, 1, false), tuple(0, 50, 1, false));
        assertThat(positions.get(0).bin()).isSameAs(first);
        assertThat(positions.get(1).bin()).isSameAs(second);
        assertThat(packer.isValid(List.of(new Box(100, 50, 10), new Box(100, 50, 10)))).isTrue();
        assertThat(packer.isValid(List.of(new Box(100, 50, 10), new Box(100, 50, 10), new Box(100, 50, 10)))).isFalse();
        assertThat(packer.getCount(new Box(100, 50, 10))).isEqualTo(2);
    }

    @Test
    void fullFootprintBinsStackOnSeparateLevels() {
        // Two bins that each fill the whole footprint can only coexist by stacking on separate levels.
        // a fills the floor (level 1); the next row finds no width left, so b starts level 2, again at the origin.
        TestBin a = new TestBin("a", 100, 100, 10);
        TestBin b = new TestBin("b", 100, 100, 10);
        BinPacking<TestContainer, TestBin> packer = packer(100, 100, 100);

        assertThat(packer.isValid(List.of(a, b))).isTrue();
        assertThat(packer.pack(List.of(a, b)))
                .extracting(Position::bin, Position::xbl, Position::ybl, Position::level, Position::rotate)
                .containsExactly(tuple(a, 0, 0, 1, false), tuple(b, 0, 0, 2, false));
    }

    @Test
    void stackCountCapsBinToLevelOne() {
        // A stackCount of 1 forbids the bin from any level above 1, so only one can ever be placed.
        TestBin flat = new TestBin("f", 100, 100, 10, 1);
        assertThat(packer(100, 100, 100).getCount(flat)).isEqualTo(1);
        // The same footprint with a stack count of 3 goes three levels high and no higher, although the container
        // (height 100) has room for ten levels: of four such bins the fourth is left out.
        TestBin a = new TestBin("a", 100, 100, 10, 3);
        TestBin b = new TestBin("b", 100, 100, 10, 3);
        TestBin c = new TestBin("c", 100, 100, 10, 3);
        assertThat(packer(100, 100, 100).pack(List.of(a, b, c, new TestBin("d", 100, 100, 10, 3))))
                .extracting(Position::bin, Position::level)
                .containsExactly(tuple(a, 1), tuple(b, 2), tuple(c, 3));
        assertThat(packer(100, 100, 100).getCount(a)).isEqualTo(3);
    }

    @Test
    void getCountFindsHowManyIdenticalBinsFit() {
        TestContainer container = new TestContainer(100, 40, 10);
        // Footprint 25x40 => 4 per level; height 10 == container height => exactly one level fits.
        assertThat(new BinPacking<TestContainer, TestBin>(container).getCount(new TestBin("u", 25, 40, 10)))
                .isEqualTo(4);
    }

    @Test
    void binTallerThanContainerDoesNotFit() {
        // Length and width fit, but height 200 > container height 100 => must be rejected.
        assertThat(packer(100, 100, 100).isValid(List.of(new TestBin("tall", 10, 10, 200)))).isFalse();
    }

    @Test
    void stackedBinsCannotExceedContainerHeight() {
        // 10-tall full-footprint bins in a height-25 container: two stack (0-10, 10-20); a third (20-30)
        // would exceed the container, so getCount is 2 and three bins are not all placeable.
        BinPacking<TestContainer, TestBin> packer = packer(100, 100, 25);
        TestBin a = new TestBin("a", 100, 100, 10);
        TestBin b = new TestBin("b", 100, 100, 10);
        TestBin c = new TestBin("c", 100, 100, 10);

        assertThat(packer.getCount(new TestBin("s", 100, 100, 10))).isEqualTo(2);
        assertThat(packer.isValid(List.of(a, b, c))).isFalse();
        assertThat(packer.pack(List.of(a, b, c))).extracting(Position::bin, Position::level)
                .containsExactly(tuple(a, 1), tuple(b, 2));
    }

    @Test
    void mixedHeightLevelsStackByTheirOwnHeight() {
        // Levels of 20 + 5 + 5 = 30 exactly fill a height-30 container, so all three full-footprint bins fit
        // (each level's offset counts only its own height, not the tallest bin overall).
        TestBin t = new TestBin("t", 100, 100, 20);
        TestBin s1 = new TestBin("s1", 100, 100, 5);
        TestBin s2 = new TestBin("s2", 100, 100, 5);
        List<TestBin> bins = List.of(t, s1, s2);
        assertThat(packer(100, 100, 30).isValid(bins)).isTrue();
        assertThat(packer(100, 100, 30).pack(bins)).extracting(Position::bin, Position::level)
                .containsExactly(tuple(t, 1), tuple(s1, 2), tuple(s2, 3));
        // One unit shorter and the last 5-tall level (25..30) no longer fits.
        assertThat(packer(100, 100, 29).isValid(bins)).isFalse();
        assertThat(packer(100, 100, 29).pack(bins)).extracting(Position::bin, Position::level)
                .containsExactly(tuple(t, 1), tuple(s1, 2));
        // The offset of a level is the tallest bin of each level below, not the first one placed there. By footprint
        // the order is low (60 x 100), top (50 x 100), high (40 x 100): low opens level 1 at x 0, top does not fit
        // the 40 left in the row in either orientation, high does (x 60); the floor is then full. Level 2 starts at
        // 9 (high), not at 4 (low): a 2-tall top would end at 11 > 10 and is left out, a 1-tall top (9 + 1 = 10)
        // fits.
        TestBin low = new TestBin("low", 60, 100, 4);
        TestBin high = new TestBin("high", 40, 100, 9);
        assertThat(packer(100, 100, 10).pack(List.of(low, high, new TestBin("top", 50, 100, 2))))
                .extracting(Position::bin, Position::xbl, Position::level)
                .containsExactly(tuple(low, 0, 1), tuple(high, 60, 1));
        TestBin top = new TestBin("top", 50, 100, 1);
        assertThat(packer(100, 100, 10).pack(List.of(low, high, top)))
                .extracting(Position::bin, Position::xbl, Position::level)
                .containsExactly(tuple(low, 0, 1), tuple(high, 60, 1), tuple(top, 0, 2));
    }

    @Test
    void isValidIsConsistentWithPack() {
        // isValid is "pack placed every bin": true for the two bins that fill the 60 x 30 floor side by side, false
        // as soon as one more is handed in, although pack still places the first two exactly as before.
        TestBin a = new TestBin("a", 30, 30, 10);
        TestBin b = new TestBin("b", 30, 30, 10);
        TestBin c = new TestBin("c", 30, 30, 10);
        BinPacking<TestContainer, TestBin> packer = packer(60, 30, 10);

        assertThat(packer.pack(List.of(a, b))).extracting(Position::bin, Position::xbl, Position::ybl)
                .containsExactly(tuple(a, 0, 0), tuple(b, 30, 0));
        assertThat(packer.isValid(List.of(a, b))).isTrue();
        assertThat(packer.pack(List.of(a, b, c))).isEqualTo(packer.pack(List.of(a, b)));
        assertThat(packer.isValid(List.of(a, b, c))).isFalse();
    }

    /**
     * A bin with value equality only, as a record gives it: two boxes of the same size are equal.
     */
    private record Box(int length, int width, int height) implements Bin<Box> {

        @Override
        public int getLength() {
            return length;
        }

        @Override
        public int getWidth() {
            return width;
        }

        @Override
        public int getHeight() {
            return height;
        }

        @Override
        public Box copy() {
            return new Box(length, width, height);
        }
    }

}
