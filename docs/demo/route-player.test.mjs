// Copyright the original author or authors.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      https://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

// Drives docs/assets/js/route-player.js in jsdom through every stage of every story, with and without reduced
// motion, and checks the DOM against the story data: panel text, cost, routes, cars, stop colours, ARIA state,
// autoplay, wrap-around and script errors.
//
// Usage (jsdom is the only dependency; install it outside the repository):
//   cd "$(mktemp -d)" && npm install --no-save jsdom@31 && cp <repo>/docs/demo/route-player.test.mjs . \
//       && node route-player.test.mjs <repo>
import {JSDOM} from 'jsdom';
import fs from 'node:fs';
import path from 'node:path';
import assert from 'node:assert/strict';

const root = process.argv[2];
const demos = path.join(root, 'docs/assets/demos');
const script = fs.readFileSync(path.join(root, 'docs/assets/js/route-player.js'), 'utf8');
const stories = fs.readdirSync(demos).filter(f => f.endsWith('.json')).map(f => f.replace('.json', ''));
const fmt = new Intl.NumberFormat('en-US');
let checks = 0;

for (const reduced of [true, false]) {
    for (const story of stories) {
        const data = JSON.parse(fs.readFileSync(path.join(demos, `${story}.json`), 'utf8'));
        const dom = new JSDOM(`<!doctype html><body><figure class="lo-player" data-story="${story}" data-autoplay>
      <p><img src="x.png" alt="poster"></p></figure></body>`,
            {
                url: 'https://example.org/lilium-optimization/algorithms/x/',
                runScripts: 'outside-only',
                pretendToBeVisual: true
            });
        const w = dom.window;
        const errors = [];
        w.addEventListener('error', e => errors.push(e.message));
        w.matchMedia = q => ({
            matches: reduced && q.includes('reduce'), addEventListener() {
            }, removeEventListener() {
            }
        });
        w.IntersectionObserver = class {
            constructor(cb) {
                this.cb = cb;
            }

            observe() {
                this.cb([{isIntersecting: true}]);
            }
        };
        w.SVGElement.prototype.getTotalLength = function () {
            return 100;
        };
        w.SVGElement.prototype.getPointAtLength = function (d) {
            return {x: d, y: d / 2};
        };
        w.fetch = async url => {
            assert.equal(String(url), `https://example.org/lilium-optimization/assets/demos/${story}.json`);
            return {ok: true, json: async () => data};
        };
        // The script resolves its data next to its own URL; emulate document.currentScript.
        const el = w.document.createElement('script');
        el.src = 'https://example.org/lilium-optimization/assets/js/route-player.js';
        Object.defineProperty(w.document, 'currentScript', {value: el, configurable: true});
        w.eval(script);
        await new Promise(r => setTimeout(r, 20));
        const fig = w.document.querySelector('figure');
        assert.ok(fig.classList.contains('lo-player--ready'), `${story}: player not ready`);
        assert.ok(!fig.querySelector(':scope > p'), `${story}: poster paragraph not removed`);
        assert.ok(fig.querySelector('.lo-player__frame > img'), `${story}: poster not moved into the frame`);
        const rail = [...fig.querySelectorAll('.lo-player__rail button')];
        assert.equal(rail.length, data.stages.length, `${story}: rail length`);
        // Under reduced motion autoplay never starts; otherwise it is playing.
        const play = fig.querySelectorAll('.lo-player__button')[1];
        assert.equal(play.getAttribute('aria-label'), reduced ? 'Play all steps' : 'Pause', `${story}: autoplay state`);
        for (let i = data.stages.length - 1; i >= 0; i--) {   // backwards, to exercise route removal as well
            rail[i].click();
            const stage = data.stages[i];
            assert.equal(play.getAttribute('aria-label'), 'Play all steps', `${story}: a click must stop autoplay`);
            assert.equal(fig.querySelector('.lo-player__heading').textContent, stage.name);
            assert.equal(fig.querySelector('.lo-player__description').textContent, stage.description);
            assert.equal(fig.querySelector('.lo-player__step').textContent, `Step ${i + 1} of ${data.stages.length}`);
            assert.equal(rail[i].getAttribute('aria-current'), 'step');
            assert.equal(fig.querySelectorAll('[aria-current]').length, 1);
            await new Promise(r => setTimeout(r, reduced ? 0 : 1300));    // let draw-in and fade-out finish
            const cost = fig.querySelector('.lo-player__cost-value').textContent;
            assert.equal(cost, stage.cost ? fmt.format(stage.cost) : '—', `${story}/${stage.name}: cost`);
            const routes = fig.querySelectorAll('.lo-routes .lo-route');
            assert.equal(routes.length, stage.routes.length, `${story}/${stage.name}: route count`);
            assert.equal(fig.querySelectorAll('.lo-cars .lo-car').length, stage.routes.length, `${story}: car count`);
            const shown = [...fig.querySelectorAll('.lo-stop:not(.lo-stop--hidden) text')].map(t => t.textContent).sort();
            assert.deepEqual(shown, [...stage.shown].sort(), `${story}/${stage.name}: shown stops`);
            for (const route of stage.routes) {
                const n = route.vehicle ? (parseInt(route.vehicle.slice(1), 10) - 1) % 6 + 1 : 0;
                for (const code of route.stops) {
                    const dot = [...fig.querySelectorAll('.lo-stop')].find(g => g.querySelector('text').textContent === code)
                        .querySelector('.lo-stop__dot');
                    assert.equal(dot.style.fill, n ? `var(--lo-v${n})` : 'var(--lo-faint)', `${story}: colour of ${code}`);
                }
            }
            const fleet = fig.querySelectorAll('.lo-player__fleet li');
            assert.ok(fleet.length >= stage.routes.filter(r => r.vehicle).length, `${story}: fleet list`);
            assert.ok(fig.querySelector('svg title').textContent.includes(stage.name), `${story}: svg title`);
            checks++;
        }
        // Live region announces user-initiated changes.
        assert.ok(fig.querySelector('.lo-player__live').textContent.startsWith('Step 1 of'), `${story}: live region`);
        // Keyboard-reachable controls are real buttons with names.
        for (const b of fig.querySelectorAll('button')) {
            assert.ok(b.getAttribute('aria-label') || b.textContent.trim(), `${story}: unnamed button`);
        }
        // Next wraps around from the last stage to the first.
        rail[data.stages.length - 1].click();
        fig.querySelectorAll('.lo-player__button')[2].click();
        assert.equal(fig.querySelector('.lo-player__step').textContent, `Step 1 of ${data.stages.length}`);
        assert.deepEqual(errors, [], `${story}: script errors`);
        w.close();
    }
}
console.log(`${stories.length} stories, ${checks} stage checks, both motion settings: OK`);
