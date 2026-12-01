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

package com.github.liliumsoftware.optimization.clarkewright;

import com.github.liliumsoftware.optimization.domain.Nodeable;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.concurrent.ForkJoinPool;
import java.util.stream.IntStream;

/**
 * The savings of one {@link AbstractClarkeWrightAlgorithm#getSavings} call, held in primitive arrays and presented as
 * a best-first {@code List<Saving>}.
 *
 * <p>A saving is stored as two primitives: its value, encoded as a {@code long} whose signed order is the reverse of
 * {@link Double#compare} (so ascending keys are best first), and the positions of its two customers in the node array,
 * packed into one {@code int} (16 bits each, hence at most {@value #MAX_NODES} nodes). Because the savings are
 * generated pool by pool, origin by origin and destination by destination in node order, the packed positions
 * compare exactly as the generation order does. The arrays are sorted together once, by a merge sort: value
 * descending, then plain value descending (only when some pool uses β &gt; 0, carried in a third array that is
 * dropped after the sort), then origin code ascending (through a precomputed rank of the node codes, equal codes
 * sharing a rank), then generation order. The last key makes the order total, so the result does not depend on the
 * sort's stability or on how the work is split between threads, and it is exactly the order the stable sort of saving
 * objects gave before. 12 bytes per saving are retained (plus 12, or 28 with plain values, while sorting), instead of
 * two objects and three list slots.
 *
 * <p>{@link #get(int)} creates the {@link Saving} on demand (the same node instances and value as before). The list is
 * modifiable, as {@code getSavings} documents: {@link #clear()} releases the arrays; the first other modification
 * ({@code set}, {@code add}, {@code remove}, sorting, …) copies the savings into an ordinary {@link ArrayList} once and
 * works on that from then on. Not thread-safe, like {@code ArrayList}.
 */
final class SavingsList extends AbstractList<Saving> implements RandomAccess {

    /**
     * The most nodes one list can refer to: a node position takes 16 bits of the packed pair.
     */
    static final int MAX_NODES = 1 << 16;
    /**
     * Ranges at most this long are sorted on the calling thread; larger ones are split between fork-join workers.
     */
    private static final int SEQUENTIAL_THRESHOLD = 1 << 14;
    /**
     * Ranges at most this long are sorted by insertion.
     */
    private static final int INSERTION_THRESHOLD = 32;

    private Nodeable<?>[] nodes;
    private long[] keys;
    private int[] pairs;
    private int size;
    private List<Saving> copy;

    private SavingsList(Builder builder) {
        this.nodes = builder.nodes;
        this.keys = builder.keys;
        this.pairs = builder.pairs;
        this.size = builder.size;
        new Sorter(builder.plainKeys, builder.codeRanks()).run();
    }

    /**
     * The sort key of a value: ascending keys order the values as descending {@link Double#compare} does.
     */
    static long key(double value) {
        long bits = Double.doubleToLongBits(value);
        return ~(bits ^ ((bits >> 63) & Long.MAX_VALUE));
    }

    /**
     * The value of a key made by {@link #key(double)}.
     */
    static double value(long key) {
        long bits = ~key;
        return Double.longBitsToDouble(bits ^ ((bits >> 63) & Long.MAX_VALUE));
    }

    @Override
    public Saving get(int index) {
        if (copy != null) {
            return copy.get(index);
        }
        Objects.checkIndex(index, size);
        int pair = pairs[index];
        return new Saving(nodes[pair >>> 16], nodes[pair & 0xFFFF], value(keys[index]));
    }

    @Override
    public int size() {
        return copy != null ? copy.size() : size;
    }

    /**
     * Empties the list and releases its arrays.
     */
    @Override
    public void clear() {
        modCount++;
        copy = null;
        release();
    }

    @Override
    public Saving set(int index, Saving element) {
        return modifiable().set(index, element);
    }

    @Override
    public void add(int index, Saving element) {
        modCount++;
        modifiable().add(index, element);
    }

    @Override
    public Saving remove(int index) {
        modCount++;
        return modifiable().remove(index);
    }

    @Override
    protected void removeRange(int fromIndex, int toIndex) {
        modCount++;
        modifiable().subList(fromIndex, toIndex).clear();
    }

    /**
     * The savings as an ordinary list, created on the first modification other than {@link #clear()}.
     */
    private List<Saving> modifiable() {
        if (copy == null) {
            List<Saving> savings = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                savings.add(get(i));
            }
            release();
            copy = savings;
        }
        return copy;
    }

    private void release() {
        nodes = null;
        keys = null;
        pairs = null;
        size = 0;
    }

    /**
     * Collects the savings in generation order; {@link #build()} sorts them.
     */
    static final class Builder {

        private final Nodeable<?>[] nodes;
        private final long[] keys;
        private final int[] pairs;
        private final long[] plainKeys;
        private int size;

        /**
         * A builder for at most {@code capacity} savings between {@code nodes}.
         *
         * @param nodes      every node a saving may refer to, by position
         * @param capacity   the most savings {@link #add} will be called with
         * @param withPlains whether the plain values are a separate sort key (some β &gt; 0); otherwise they equal
         *                   the values and are not stored
         * @throws IllegalArgumentException if there are more than {@link #MAX_NODES} nodes
         */
        Builder(List<? extends Nodeable<?>> nodes, int capacity, boolean withPlains) {
            if (nodes.size() > MAX_NODES) {
                throw new IllegalArgumentException("At most " + MAX_NODES + " customers can be paired in one savings"
                        + " list, got " + nodes.size());
            }
            this.nodes = nodes.toArray(new Nodeable<?>[0]);
            this.keys = new long[capacity];
            this.pairs = new int[capacity];
            this.plainKeys = withPlains ? new long[capacity] : null;
        }

        /**
         * Appends a saving. Savings must be added in ascending order of {@code (origin, destination)}: that is the
         * generation order savings equal in every other key keep.
         *
         * @param origin      position of the customer that ends the first route
         * @param destination position of the customer that begins the second route
         * @param value       the saving
         * @param plain       its plain (unblended) value; equal to {@code value} unless β &gt; 0
         */
        void add(int origin, int destination, double value, double plain) {
            keys[size] = key(value);
            pairs[size] = (origin << 16) | destination;
            if (plainKeys != null) {
                plainKeys[size] = key(plain);
            }
            size++;
        }

        /**
         * Sorts the savings best first.
         *
         * @return the list; this builder must not be used afterwards
         */
        List<Saving> build() {
            return new SavingsList(this);
        }

        /**
         * The rank of every node's code in ascending {@link String#compareTo} order; equal codes share a rank.
         */
        private int[] codeRanks() {
            Integer[] byCode = new Integer[nodes.length];
            for (int i = 0; i < byCode.length; i++) {
                byCode[i] = i;
            }
            Arrays.sort(byCode, (a, b) -> nodes[a].getCode().compareTo(nodes[b].getCode()));
            int[] ranks = new int[nodes.length];
            int rank = 0;
            for (int i = 0; i < byCode.length; i++) {
                if (i > 0 && !nodes[byCode[i]].getCode().equals(nodes[byCode[i - 1]].getCode())) {
                    rank++;
                }
                ranks[byCode[i]] = rank;
            }
            return ranks;
        }
    }

    /**
     * Merge sort of the parallel arrays (keys, packed pairs and, when present, plain keys). Large arrays are sorted
     * on the common fork-join pool (unless it has a single worker); the comparison is a total order, so the result is
     * the same however the work is split.
     */
    private final class Sorter {

        private final long[] plainKeys;
        private final int[] codeRanks;
        private final long[] keyBuffer;
        private final int[] pairBuffer;
        private final long[] plainBuffer;

        private Sorter(long[] plainKeys, int[] codeRanks) {
            this.plainKeys = plainKeys;
            this.codeRanks = codeRanks;
            this.keyBuffer = new long[size];
            this.pairBuffer = new int[size];
            this.plainBuffer = plainKeys == null ? null : new long[size];
        }

        /**
         * Sorts runs of at least {@link #SEQUENTIAL_THRESHOLD} savings (a power-of-two number of them, up to four per
         * worker of the common fork-join pool) in parallel, then merges neighbouring runs level by level, the merges
         * of one level in parallel.
         */
        private void run() {
            int parallelism = ForkJoinPool.getCommonPoolParallelism();
            int runs = 1;
            while (runs < 4 * parallelism && size / (2L * runs) >= SEQUENTIAL_THRESHOLD) {
                runs *= 2;
            }
            if (runs == 1 || parallelism == 1) {
                sort(0, size);
                return;
            }
            int width = (size + runs - 1) / runs;
            IntStream.range(0, runs).parallel().forEach(run -> sort(Math.min(size, run * width),
                    Math.min(size, (run + 1) * width)));
            for (long merged = width; merged < size; merged *= 2) {
                long step = 2 * merged;
                long half = merged;
                IntStream.range(0, (int) ((size + step - 1) / step)).parallel().forEach(pair -> {
                    long low = pair * step;
                    long middle = low + half;
                    if (middle < size) {
                        merge((int) low, (int) middle, (int) Math.min(size, low + step));
                    }
                });
            }
        }

        /**
         * Whether the saving at {@code first} comes before the one at {@code second}: value descending, plain value
         * descending, origin code ascending, generation order.
         */
        private boolean before(int first, int second) {
            if (keys[first] != keys[second]) {
                return keys[first] < keys[second];
            }
            if (plainKeys != null && plainKeys[first] != plainKeys[second]) {
                return plainKeys[first] < plainKeys[second];
            }
            int firstRank = codeRanks[pairs[first] >>> 16];
            int secondRank = codeRanks[pairs[second] >>> 16];
            if (firstRank != secondRank) {
                return firstRank < secondRank;
            }
            return Integer.compareUnsigned(pairs[first], pairs[second]) < 0;
        }

        private void sort(int low, int high) {
            if (high - low <= INSERTION_THRESHOLD) {
                insertionSort(low, high);
                return;
            }
            int middle = (low + high) >>> 1;
            sort(low, middle);
            sort(middle, high);
            merge(low, middle, high);
        }

        private void insertionSort(int low, int high) {
            for (int i = low + 1; i < high; i++) {
                for (int j = i; j > low && before(j, j - 1); j--) {
                    swap(j, j - 1);
                }
            }
        }

        private void swap(int first, int second) {
            long key = keys[first];
            keys[first] = keys[second];
            keys[second] = key;
            int pair = pairs[first];
            pairs[first] = pairs[second];
            pairs[second] = pair;
            if (plainKeys != null) {
                long plain = plainKeys[first];
                plainKeys[first] = plainKeys[second];
                plainKeys[second] = plain;
            }
        }

        /**
         * Merges the sorted ranges {@code [low, middle)} and {@code [middle, high)} in place, through the buffers.
         */
        private void merge(int low, int middle, int high) {
            if (!before(middle, middle - 1)) {
                return;
            }
            int left = low;
            int right = middle;
            int out = low;
            while (left < middle && right < high) {
                int from;
                if (before(right, left)) {
                    from = right;
                    right++;
                } else {
                    from = left;
                    left++;
                }
                keyBuffer[out] = keys[from];
                pairBuffer[out] = pairs[from];
                if (plainKeys != null) {
                    plainBuffer[out] = plainKeys[from];
                }
                out++;
            }
            int rest = middle - left;
            System.arraycopy(keys, left, keyBuffer, out, rest);
            System.arraycopy(pairs, left, pairBuffer, out, rest);
            System.arraycopy(keyBuffer, low, keys, low, out + rest - low);
            System.arraycopy(pairBuffer, low, pairs, low, out + rest - low);
            if (plainKeys != null) {
                System.arraycopy(plainKeys, left, plainBuffer, out, rest);
                System.arraycopy(plainBuffer, low, plainKeys, low, out + rest - low);
            }
        }
    }

}
