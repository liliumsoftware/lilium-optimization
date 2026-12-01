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

package com.github.liliumsoftware.optimization.validation;

import com.github.liliumsoftware.optimization.support.TestInvalidNode;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestValidation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pins {@link ValidationChecker#getPartition()}: both lists of one {@link ValidationChecker#validate(List)} run, read
 * together, so a reader on another thread can never pair the valid nodes of one run with the invalid nodes of another
 * (which two separate calls of {@link ValidationChecker#getValidNodes()} and
 * {@link ValidationChecker#getInvalidNodes()} can).
 */
class ValidationCheckerPartitionTest {

    private static final int NODES = 50;
    private static final int MIN_READS = 100_000;
    private static final long GUARD_NANOS = TimeUnit.SECONDS.toNanos(10);

    private final TestValidation checker = new TestValidation();

    private static List<TestNode> nodes(String prefix, int demand) {
        List<TestNode> nodes = new ArrayList<>();
        for (int i = 0; i < NODES; i++) {
            nodes.add(TestNode.customer(prefix + i, i, 0, demand));
        }
        return nodes;
    }

    @Test
    void aPublicPartitionSnapshotsCallerOwnedLists() {
        List<String> values = new ArrayList<>(List.of("original"));
        ValidationChecker.Partition<String, String> partition = new ValidationChecker.Partition<>(values, values);
        values.clear();
        assertThat(partition.valid()).containsExactly("original");
        assertThat(partition.invalid()).containsExactly("original");
        assertThatThrownBy(() -> partition.valid().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> partition.invalid().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void thereIsNoPartitionBeforeTheFirstRun() {
        assertThat(checker.getPartition()).isNull();
    }

    @Test
    void thePartitionHoldsBothListsOfTheLastRun() {
        TestNode good = TestNode.customer("good", 1, 0, 3);
        TestNode bad = TestNode.customer("bad", 2, 0, 0);

        checker.validate(List.of(good, bad));
        ValidationChecker.Partition<TestNode, TestInvalidNode> partition = checker.getPartition();

        assertThat(partition.valid()).containsExactly(good).isSameAs(checker.getValidNodes());
        assertThat(partition.invalid()).extracting(TestInvalidNode::code).containsExactly("bad");
        assertThat(partition.invalid()).isSameAs(checker.getInvalidNodes());
        assertThatThrownBy(() -> partition.valid().add(bad)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> partition.invalid().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aLaterRunPublishesANewPartitionAndLeavesTheOldOneAlone() {
        checker.validate(nodes("v", 1));
        ValidationChecker.Partition<TestNode, TestInvalidNode> first = checker.getPartition();

        checker.validate(nodes("i", 0));
        ValidationChecker.Partition<TestNode, TestInvalidNode> second = checker.getPartition();

        assertThat(second).isNotSameAs(first);
        assertThat(first.valid()).hasSize(NODES);
        assertThat(first.invalid()).isEmpty();
        assertThat(second.valid()).isEmpty();
        assertThat(second.invalid()).hasSize(NODES);
    }

    @Test
    void aConcurrentReaderNeverSeesTheListsOfTwoDifferentRuns() throws InterruptedException {
        // The writer alternates a run that accepts all 50 nodes with one that rejects all 50, so the two lists of
        // every run have 50 elements together; lists taken from two different runs have 0 or 100.
        List<TestNode> allValid = nodes("v", 1);
        List<TestNode> allInvalid = nodes("i", 0);
        checker.validate(allValid);
        AtomicBoolean stop = new AtomicBoolean();
        CountDownLatch writing = new CountDownLatch(1);
        Thread writer = new Thread(() -> {
            while (!stop.get()) {
                checker.validate(allInvalid);
                checker.validate(allValid);
                writing.countDown();
            }
        }, "validation-writer");
        writer.start();
        boolean sawAcceptingRun = false;
        boolean sawRejectingRun = false;
        long torn = 0;
        try {
            assertThat(writing.await(10, TimeUnit.SECONDS)).isTrue();
            // Reads until both kinds of run were seen (the reader really overlapped the writer); the deadline only
            // keeps a starved writer from hanging the test.
            long deadline = System.nanoTime() + GUARD_NANOS;
            for (int reads = 0; reads < MIN_READS || !(sawAcceptingRun && sawRejectingRun); reads++) {
                if (reads >= MIN_READS && System.nanoTime() > deadline) {
                    break;
                }
                ValidationChecker.Partition<TestNode, TestInvalidNode> partition = checker.getPartition();
                int valid = partition.valid().size();
                if (valid + partition.invalid().size() != NODES) {
                    torn++;
                }
                sawAcceptingRun |= valid == NODES;
                sawRejectingRun |= valid == 0;
            }
        } finally {
            stop.set(true);
            writer.join(TimeUnit.SECONDS.toMillis(10));
        }

        assertThat(torn).as("partitions mixing two runs").isZero();
        assertThat(sawAcceptingRun && sawRejectingRun).as("the reader overlapped both kinds of run").isTrue();
    }

}
