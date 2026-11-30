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

/*
 * Route player: replays one story of actual library results (docs/demo/ExportSiteDemos.java, rendered by
 * docs/demo/RenderSite.java) over the shared Atlas map. Markup:
 *
 *   <figure class="lo-player" data-story="two-opt" [data-autoplay]> <img poster> </figure>
 *
 * Routes a stage changes are drawn in along their streets; unchanged routes stay; cars drive every route. Without
 * JavaScript the poster (the story's final stage) remains. Autoplay runs only while the player is on screen and never
 * under prefers-reduced-motion; any control press stops it.
 */
(() => {
    'use strict';

    const SCRIPT = document.currentScript;
    const BASE = new URL('../demos/', SCRIPT ? SCRIPT.src : window.location.href);
    const NS = 'http://www.w3.org/2000/svg';
    const WAITING = 'var(--lo-faint)';
    const ZONES = {West: 'var(--lo-v1)', East: 'var(--lo-v2)', South: 'var(--lo-v3)'};
    const SPEED = 46;          // map units per second
    const DRAW_MS = 1100;      // draw-in of a changed route
    const DWELL_MS = 2600;     // time on a stage while autoplaying, after the draw-in
    const LAST_DWELL_MS = 4600;
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
    const number = new Intl.NumberFormat('en-US');
    let counter = 0;

    const ICONS = {
        previous: 'M15.4 6.6 14 5.2 7.2 12l6.8 6.8 1.4-1.4L10 12z',
        next: 'M8.6 17.4 10 18.8l6.8-6.8L10 5.2 8.6 6.6 14 12z',
        play: 'M8 5.5v13l10.5-6.5z',
        pause: 'M7 5.5h3.6v13H7zm6.4 0H17v13h-3.6z',
    };

    function svg(name, attributes = {}, parent = null) {
        const element = document.createElementNS(NS, name);
        for (const [key, value] of Object.entries(attributes)) {
            element.setAttribute(key, String(value));
        }
        if (parent) {
            parent.appendChild(element);
        }
        return element;
    }

    function html(name, attributes = {}, parent = null, text = null) {
        const element = document.createElement(name);
        for (const [key, value] of Object.entries(attributes)) {
            element.setAttribute(key, String(value));
        }
        if (text !== null) {
            element.textContent = text;
        }
        if (parent) {
            parent.appendChild(element);
        }
        return element;
    }

    function icon(name) {
        const element = svg('svg', {viewBox: '0 0 24 24', 'aria-hidden': 'true', focusable: 'false'});
        svg('path', {d: ICONS[name]}, element);
        return element;
    }

    function vehicleColor(vehicle) {
        if (!vehicle) {
            return WAITING;
        }
        const index = (parseInt(vehicle.slice(1), 10) - 1) % 6;
        return `var(--lo-v${index + 1})`;
    }

    function routeKey(route) {
        return `${route.vehicle || route.code}|${route.stops.join(',')}`;
    }

    class Player {

        constructor(figure) {
            this.figure = figure;
            this.id = `lo${++counter}`;
            this.autoplay = figure.hasAttribute('data-autoplay') && !reducedMotion.matches;
            this.playing = false;
            this.visible = false;
            this.index = -1;
            this.routes = new Map();
            this.timer = null;
            this.frame = null;
            this.started = performance.now();
        }

        async load() {
            const response = await fetch(new URL(`${this.figure.dataset.story}.json`, BASE));
            if (!response.ok) {
                throw new Error(`${response.status} ${response.url}`);
            }
            this.story = await response.json();
            this.build();
            this.show(0, false);
            this.figure.classList.add('lo-player--ready');
            requestAnimationFrame(() => requestAnimationFrame(() => this.figure.classList.add('lo-player--live')));
            this.observe();
        }

        build() {
            const figure = this.figure;
            const poster = figure.querySelector('img');
            const frame = html('div', {class: 'lo-player__frame'});
            figure.prepend(frame);
            if (poster) {
                const wrapper = poster.closest('p');   // Markdown wraps the poster in a paragraph
                frame.appendChild(poster);
                if (wrapper && !wrapper.textContent.trim() && !wrapper.children.length) {
                    wrapper.remove();
                }
            }
            const [x, y, width, height] = this.story.viewBox;
            this.svg = svg('svg', {
                viewBox: `${x} ${y} ${width} ${height}`, role: 'img', 'aria-labelledby': `${this.id}-title`,
            }, frame);
            this.title = svg('title', {id: `${this.id}-title`}, this.svg);
            for (const theme of ['light', 'dark']) {
                svg('image', {
                    href: new URL(`atlas-${theme}.png`, BASE).href, x, y, width, height,
                    preserveAspectRatio: 'none', class: `lo-map-${theme}`,
                }, this.svg);
            }
            this.routeLayer = svg('g', {class: 'lo-routes'}, this.svg);
            this.stopLayer = svg('g', {class: 'lo-stops'}, this.svg);
            this.carLayer = svg('g', {class: 'lo-cars'}, this.svg);

            this.stops = new Map();
            for (const [code, [cx, cy]] of Object.entries(this.story.stops)) {
                const group = svg('g', {class: 'lo-stop lo-stop--hidden'}, this.stopLayer);
                svg('circle', {class: 'lo-stop__ring', cx, cy, r: 11.3}, group);
                const dot = svg('circle', {class: 'lo-stop__dot', cx, cy, r: 9}, group);
                const label = svg('text', {x: cx, y: cy + .4}, group);
                label.textContent = code;
                this.stops.set(code, {group, dot, color: null});
            }
            const [dx, dy] = this.story.depot;
            const depot = svg('g', {class: 'lo-depot'}, this.svg);
            svg('rect', {class: 'lo-depot__tile', x: dx - 15, y: dy - 15, width: 30, height: 30, rx: 8}, depot);
            svg('path', {
                class: 'lo-depot__house',
                d: `M${dx - 11} ${dy - 6}L${dx} ${dy - 14}L${dx + 11} ${dy - 6}H${dx + 9}V${dy + 9}H${dx + 3}V${dy + 2}`
                    + `H${dx - 3}V${dy + 9}H${dx - 9}V${dy - 6}Z`,
            }, depot);

            const body = html('div', {class: 'lo-player__body'});
            const text = html('div', {}, body);
            this.stepLabel = html('p', {class: 'lo-player__step'}, text);
            this.heading = html('p', {class: 'lo-player__heading'}, text);
            this.description = html('p', {class: 'lo-player__description'}, text);
            const cost = html('div', {class: 'lo-player__cost'}, body);
            this.costValue = html('span', {class: 'lo-player__cost-value'}, cost);
            html('span', {class: 'lo-player__cost-label'}, cost, 'total route cost');
            this.delta = html('span', {class: 'lo-player__delta', hidden: ''}, cost);
            this.fleet = html('ul', {class: 'lo-player__fleet', 'aria-label': 'Vehicles'}, body);
            this.live = html('p', {class: 'lo-player__live', 'aria-live': 'polite'}, body);

            const controls = html('div', {class: 'lo-player__controls'});
            const previous = html('button', {type: 'button', class: 'lo-player__button', 'aria-label': 'Previous step'},
                controls);
            previous.appendChild(icon('previous'));
            this.playButton = html('button', {type: 'button', class: 'lo-player__button'}, controls);
            const next = html('button', {type: 'button', class: 'lo-player__button', 'aria-label': 'Next step'},
                controls);
            next.appendChild(icon('next'));
            const stages = this.story.stages;
            this.rail = html('div', {
                class: `lo-player__rail${stages.length > 7 ? ' lo-player__rail--compact' : ''}`,
                role: 'group', 'aria-label': 'Steps',
            }, controls);
            this.railButtons = stages.map((stage, i) => {
                const button = html('button', {type: 'button', 'aria-label': `Step ${i + 1}: ${stage.name}`},
                    this.rail, stages.length > 7 ? '' : stage.name);
                button.addEventListener('click', () => this.user(() => this.show(i, true)));
                return button;
            });
            previous.addEventListener('click', () => this.user(() => this.step(-1)));
            next.addEventListener('click', () => this.user(() => this.step(1)));
            this.playButton.addEventListener('click', () => {
                if (this.playing) {
                    this.pause();
                } else {
                    this.autoplay = true;
                    if (this.index === stages.length - 1) {
                        this.show(0, true);
                    }
                    this.play();
                }
            });
            frame.after(body);
            body.after(controls);
            this.updatePlayButton();
            this.baseline = stages.find(stage => stage.cost > 0)?.cost ?? 0;
        }

        user(action) {
            this.autoplay = false;
            this.pause();
            this.announce = true;
            action();
        }

        step(direction) {
            const count = this.story.stages.length;
            this.show((this.index + direction + count) % count, true);
        }

        show(index, animate) {
            const stage = this.story.stages[index];
            const previous = this.index >= 0 ? this.story.stages[this.index] : null;
            const motion = animate && !reducedMotion.matches;
            this.index = index;

            const wanted = new Map(stage.routes.map(route => [routeKey(route), route]));
            for (const [key, entry] of this.routes) {
                if (!wanted.has(key)) {
                    this.routes.delete(key);
                    entry.car.remove();
                    if (motion) {
                        entry.group.classList.add('lo-route--leaving');
                        setTimeout(() => entry.group.remove(), 480);
                    } else {
                        entry.group.remove();
                    }
                }
            }
            let order = 0;
            for (const [key, route] of wanted) {
                let entry = this.routes.get(key);
                if (!entry) {
                    entry = this.addRoute(route, motion);
                    this.routes.set(key, entry);
                }
                entry.offset = (order++ * .137) % 1;
            }

            const colors = new Map();
            for (const route of stage.routes) {
                for (const code of route.stops) {
                    colors.set(code, vehicleColor(route.vehicle));
                }
            }
            const zones = this.story.zones;
            for (const [code, stop] of this.stops) {
                const shown = stage.shown.includes(code);
                let color = colors.get(code) ?? WAITING;
                if (!stage.routes.length && zones && zones[code]) {
                    color = ZONES[zones[code]] ?? WAITING;
                }
                stop.group.classList.toggle('lo-stop--hidden', !shown);
                stop.group.classList.remove('lo-stop--changed');
                if (motion && previous && stop.color !== null && stop.color !== color && shown) {
                    void stop.group.getBoundingClientRect();
                    stop.group.classList.add('lo-stop--changed');
                }
                stop.dot.style.fill = color;
                stop.color = color;
            }
            this.renderPanel(stage, previous, motion);
            this.placeCars(performance.now());
            if (this.playing) {
                this.schedule(motion);
            }
        }

        addRoute(route, motion) {
            const color = vehicleColor(route.vehicle);
            const group = svg('g', {class: `lo-route${route.vehicle ? '' : ' lo-route--waiting'}`});
            const d = this.story.paths[route.path];
            const casing = svg('path', {class: 'lo-casing', d}, group);
            const line = svg('path', {class: 'lo-line', d}, group);
            line.style.stroke = color;
            this.routeLayer.appendChild(group);
            const length = line.getTotalLength();
            const car = this.car(color);
            const entry = {group, line, length, car, offset: 0, drawnAt: 0};
            if (!route.vehicle) {
                car.style.display = 'none';
            }
            if (motion) {
                for (const path of [casing, line]) {
                    path.style.strokeDasharray = `${length} ${length}`;
                    path.style.strokeDashoffset = `${length}`;
                    void path.getBoundingClientRect();
                    path.style.transition = `stroke-dashoffset ${DRAW_MS}ms cubic-bezier(.45,0,.25,1)`;
                    path.style.strokeDashoffset = '0';
                }
                entry.drawnAt = performance.now() + DRAW_MS;
                car.style.opacity = '0';
                setTimeout(() => {
                    for (const path of [casing, line]) {
                        path.style.strokeDasharray = '';
                        path.style.transition = '';
                    }
                    car.style.opacity = '';
                }, DRAW_MS + 40);
            }
            return entry;
        }

        car(color) {
            const car = svg('g', {class: 'lo-car'}, this.carLayer);
            const body = svg('g', {transform: 'scale(1.25)'}, car);
            svg('rect', {x: -7.6, y: -3.4, width: 16, height: 8, rx: 3, fill: 'rgba(15,28,34,.25)'}, body);
            svg('rect', {x: -8, y: -4, width: 16, height: 8, rx: 2.8, style: `fill: ${color}`}, body);
            svg('rect', {x: -4.4, y: -3.1, width: 8.2, height: 6.2, rx: 1.6, fill: '#22363a'}, body);
            svg('rect', {x: -2.6, y: -2.2, width: 4.4, height: 4.4, rx: 1, style: `fill: ${color}`}, body);
            svg('rect', {x: 6, y: -3.1, width: 1.3, height: 1.7, rx: .5, fill: '#fffbe6'}, body);
            svg('rect', {x: 6, y: 1.4, width: 1.3, height: 1.7, rx: .5, fill: '#fffbe6'}, body);
            return car;
        }

        renderPanel(stage, previous, motion) {
            const count = this.story.stages.length;
            this.stepLabel.textContent = `Step ${this.index + 1} of ${count}`;
            this.heading.textContent = stage.name;
            this.description.textContent = stage.description;
            this.title.textContent = `${this.story.title}, step ${this.index + 1} of ${count}: ${stage.name}. `
                + `${stage.description}`;
            this.tweenCost(previous && previous.cost > 0 ? previous.cost : stage.cost, stage.cost, motion);
            const delta = this.baseline > 0 && stage.cost > 0 && stage.cost !== this.baseline
                ? Math.round(100 * (stage.cost - this.baseline) / this.baseline) : null;
            if (delta === null || delta === 0) {
                this.delta.hidden = true;
            } else {
                this.delta.hidden = false;
                this.delta.textContent = delta < 0 ? `${-delta}% lower than step ${this.baselineStep() + 1}`
                    : `${delta}% higher than step ${this.baselineStep() + 1}`;
            }

            this.fleet.replaceChildren();
            const assigned = stage.routes.filter(route => route.vehicle);
            const waiting = stage.routes.length - assigned.length;
            for (const route of assigned) {
                const item = html('li', {}, this.fleet);
                const swatch = html('span', {class: 'lo-player__swatch', 'aria-hidden': 'true'}, item);
                swatch.style.color = vehicleColor(route.vehicle);
                html('strong', {}, item, route.vehicle);
                html('span', {}, item, `${route.stops.length}/${route.capacity} stops`);
                html('span', {class: 'lo-player__route-cost'}, item, number.format(route.cost));
            }
            if (waiting) {
                const item = html('li', {}, this.fleet);
                const swatch = html('span', {class: 'lo-player__swatch', 'aria-hidden': 'true'}, item);
                swatch.style.color = WAITING;
                item.append(`${waiting} ${waiting === 1 ? 'route' : 'routes'} without a vehicle yet`);
            }
            if (!stage.routes.length && this.story.zones) {
                for (const [zone, color] of Object.entries(ZONES)) {
                    const item = html('li', {}, this.fleet);
                    const swatch = html('span', {class: 'lo-player__swatch', 'aria-hidden': 'true'}, item);
                    swatch.style.color = color;
                    item.append(`${zone} zone`);
                }
            } else if (stage.unrouted.length) {
                const item = html('li', {}, this.fleet);
                const swatch = html('span', {class: 'lo-player__swatch', 'aria-hidden': 'true'}, item);
                swatch.style.color = WAITING;
                item.append(`${stage.unrouted.length} ${stage.unrouted.length === 1 ? 'stop' : 'stops'} not routed`);
            }

            this.railButtons.forEach((button, i) => {
                button.classList.toggle('lo-done', i < this.index);
                if (i === this.index) {
                    button.setAttribute('aria-current', 'step');
                } else {
                    button.removeAttribute('aria-current');
                }
            });
            if (this.announce) {
                this.live.textContent = `Step ${this.index + 1} of ${count}: ${stage.name}. `
                    + (stage.cost > 0 ? `Total route cost ${number.format(stage.cost)}.` : '');
                this.announce = false;
            }
        }

        baselineStep() {
            return this.story.stages.findIndex(stage => stage.cost > 0);
        }

        tweenCost(from, to, motion) {
            cancelAnimationFrame(this.costFrame);
            if (to === 0) {
                this.costValue.textContent = '—';
                return;
            }
            if (!motion || from === to) {
                this.costValue.textContent = number.format(to);
                return;
            }
            const start = performance.now();
            const run = now => {
                const t = Math.min(1, (now - start) / 700);
                const eased = 1 - Math.pow(1 - t, 3);
                this.costValue.textContent = number.format(Math.round(from + (to - from) * eased));
                if (t < 1) {
                    this.costFrame = requestAnimationFrame(run);
                }
            };
            this.costFrame = requestAnimationFrame(run);
        }

        placeCars(now) {
            const moving = !reducedMotion.matches;
            const elapsed = (now - this.started) / 1000;
            for (const entry of this.routes.values()) {
                if (!entry.length) {
                    continue;
                }
                const travelled = moving ? elapsed * SPEED : .31 * entry.length;
                const distance = (travelled + entry.offset * entry.length) % entry.length;
                const point = entry.line.getPointAtLength(distance);
                const ahead = entry.line.getPointAtLength(Math.min(entry.length, distance + 1.5));
                const behind = entry.line.getPointAtLength(Math.max(0, distance - 1.5));
                const angle = Math.atan2(ahead.y - behind.y, ahead.x - behind.x) * 180 / Math.PI;
                entry.car.setAttribute('transform',
                    `translate(${point.x.toFixed(2)} ${point.y.toFixed(2)}) rotate(${angle.toFixed(1)})`);
            }
        }

        animate() {
            if (this.frame !== null || reducedMotion.matches) {
                return;
            }
            const loop = now => {
                if (!this.visible || document.hidden) {
                    this.frame = null;
                    return;
                }
                this.placeCars(now);
                this.frame = requestAnimationFrame(loop);
            };
            this.frame = requestAnimationFrame(loop);
        }

        schedule(motion) {
            clearTimeout(this.timer);
            const last = this.index === this.story.stages.length - 1;
            const wait = (last ? LAST_DWELL_MS : DWELL_MS) + (motion ? DRAW_MS : 0);
            this.timer = setTimeout(() => {
                if (this.playing && this.visible && !document.hidden) {
                    this.step(1);
                } else if (this.playing) {
                    this.schedule(false);
                }
            }, wait);
        }

        play() {
            this.playing = true;
            this.updatePlayButton();
            this.schedule(false);
        }

        pause() {
            this.playing = false;
            clearTimeout(this.timer);
            this.updatePlayButton();
        }

        updatePlayButton() {
            this.playButton.replaceChildren(icon(this.playing ? 'pause' : 'play'));
            this.playButton.setAttribute('aria-label', this.playing ? 'Pause' : 'Play all steps');
        }

        observe() {
            const observer = new IntersectionObserver(entries => {
                for (const entry of entries) {
                    this.visible = entry.isIntersecting;
                }
                if (this.visible) {
                    this.animate();
                    if (this.autoplay && !this.playing) {
                        this.play();
                    }
                }
            }, {threshold: .3});
            observer.observe(this.figure);
            document.addEventListener('visibilitychange', () => {
                if (!document.hidden && this.visible) {
                    this.animate();
                }
            });
            reducedMotion.addEventListener('change', () => {
                if (reducedMotion.matches) {
                    this.autoplay = false;
                    this.pause();
                    this.placeCars(performance.now());
                } else {
                    this.animate();
                }
            });
        }
    }

    /** @param {Document|Element} root */
    function start(root = document) {
        for (const figure of root.querySelectorAll('figure.lo-player:not([data-lo-bound])')) {
            figure.setAttribute('data-lo-bound', '');
            new Player(figure).load().catch(error => {
                figure.removeAttribute('data-lo-bound');
                console.warn('route player: could not load the story', error);
            });
        }
    }

    window.loRoutePlayer = {start};
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', () => start());
    } else {
        start();
    }
})();
