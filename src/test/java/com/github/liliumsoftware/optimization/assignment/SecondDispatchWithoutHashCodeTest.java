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

package com.github.liliumsoftware.optimization.assignment;

import com.github.liliumsoftware.optimization.domain.Planable;
import com.github.liliumsoftware.optimization.domain.Trackable;
import com.github.liliumsoftware.optimization.domain.TrackableCategory;
import com.github.liliumsoftware.optimization.support.TestNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins that {@link SecondDispatchTrackableAssignment#secondDispatchOnly(List)} tells units apart by {@code equals}
 * alone. {@link Trackable} asks for equality by code and index and says nothing about {@code hashCode}, so a consumer
 * may leave it as {@code Object}'s; a unit held by two plans then used to enter the pool twice and could be booked
 * twice.
 */
class SecondDispatchWithoutHashCodeTest {

    @Test
    void aUnitHeldByTwoPlansEntersThePoolOnce() {
        Vans vans = new Vans(List.of(new Van("V"), new Van("W")));
        Run morning = new Run("morning", false);
        Run noon = new Run("noon", false);
        morning.van = vans.getTrackables().getFirst().copy();
        noon.van = vans.getTrackables().getFirst().copy();
        assertThat(morning.van).isEqualTo(noon.van).isNotSameAs(noon.van);
        assertThat(morning.van.hashCode()).as("the fixture must not define hashCode").isNotEqualTo(noon.van.hashCode());

        vans.secondDispatchOnly(List.of(morning, noon));

        assertThat(vans.getCurrentTrackables()).as("the unplanned unit, then the planned one, once")
                .extracting(Van::toString).containsExactly("W#0", "V#0");
    }

    @Test
    void theOneUnitOfThePoolIsNotBookedTwice() {
        Vans vans = new Vans(List.of(new Van("V")));
        Run morning = new Run("morning", false);
        Run noon = new Run("noon", false);
        morning.van = vans.getTrackables().getFirst().copy();
        noon.van = vans.getTrackables().getFirst().copy();
        vans.secondDispatchOnly(List.of(morning, noon));
        Run first = new Run("first", true);
        Run second = new Run("second", true);

        boolean bothAssigned = vans.assign(new ArrayList<>(List.of(first, second)));

        assertThat(bothAssigned).as("one unit cannot back two second-dispatch runs").isFalse();
        assertThat(first.van).hasToString("V#0");
        assertThat(second.van).isNull();
    }

    /**
     * Equal by code and index, as {@link Trackable} demands; {@code hashCode} deliberately left as {@code Object}'s.
     */
    private static final class Van implements Trackable<Van> {

        private final String code;
        private int index;

        private Van(String code) {
            this.code = code;
        }

        @Override
        public String getCode() {
            return code;
        }

        @Override
        public Van copy() {
            Van copy = new Van(code);
            copy.index = index;
            return copy;
        }

        @Override
        public int getIndex() {
            return index;
        }

        @Override
        public void setIndex(int index) {
            this.index = index;
        }

        @Override
        public boolean isReturns() {
            return true;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Van other && Objects.equals(other.code, code) && other.index == index;
        }

        @Override
        public int hashCode() {
            return super.hashCode();   // identity: nothing in Trackable asks for more
        }

        @Override
        public String toString() {
            return code + "#" + index;
        }

    }

    /**
     * A plan without stops; only its resource and its second-dispatch flag matter here.
     */
    private static final class Run implements Planable<Run, TestNode, Van> {

        private final String code;
        private final boolean secondDispatch;
        private Van van;

        private Run(String code, boolean secondDispatch) {
            this.code = code;
            this.secondDispatch = secondDispatch;
        }

        @Override
        public String getCode() {
            return code;
        }

        @Override
        public List<TestNode> getNodes() {
            return new ArrayList<>();
        }

        @Override
        public Van getTrackable() {
            return van;
        }

        @Override
        public long getCost() {
            return 0;
        }

        @Override
        public Run copy() {
            Run copy = new Run(code, secondDispatch);
            copy.van = van == null ? null : van.copy();
            return copy;
        }

        @Override
        public boolean isSecondDispatch() {
            return secondDispatch;
        }

    }

    /**
     * Accepts every unit for every run.
     */
    private static final class Vans extends SecondDispatchTrackableAssignment<Run, Van> {

        private Vans(List<Van> fleet) {
            super(fleet);
        }

        @Override
        protected boolean assign(Run plan, Van trackable) {
            plan.van = trackable;
            return true;
        }

        @Override
        protected boolean assign(Run plan, List<Van> trackables) {
            plan.van = trackables.isEmpty() ? null : trackables.getFirst();
            return plan.van != null;
        }

        @Override
        protected Comparator<Van> comparator(Run plan) {
            return Comparator.comparing(Van::getCode);
        }

        @Override
        protected TrackableCategory getCategory(Van trackable) {
            return new TrackableCategory() {
            };
        }

    }

}
