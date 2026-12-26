import test from 'node:test';
import assert from 'node:assert/strict';
import { LINE, MAX_MESSAGE, MOST, WHO, WITHIN_MS, counted, near, networkOf, parcel } from './rules.js';

test('the same home', () => {
  assert.equal(networkOf('203.0.113.7'), '203.0.113.7');
  assert.ok(near(networkOf('2001:db8:1:2::5'), networkOf('2001:0db8:0001:0002:aaaa:bbbb:cccc:dddd')));
  assert.ok(!near(networkOf('2001:db8:1:2::5'), networkOf('2001:db8:1:3::5')));
  assert.ok(!near(networkOf('203.0.113.7'), networkOf('203.0.113.8')));
  // What isn't known is never the same home.
  for (const x of [null, undefined, '', 'nonsense', '1:2:3']) assert.ok(!near(networkOf(x), networkOf(x)));
});
test('messages', () => {
  assert.deepEqual(parcel('{"b":"x"}'), { to: null, b: 'x' });
  assert.deepEqual(parcel('{"b":"x","to":"tv12"}'), { to: 'tv12', b: 'x' });
  for (const bad of ['', '{', 'null', '[]', '{"b":1}', '{"b":""}', '{"b":"x","to":"a b c d"}', `{"b":"${'x'.repeat(MAX_MESSAGE)}"}`]) assert.equal(parcel(bad), null);
});
test('a flood is not passed on, and is over after a while', () => {
  let tag = { id: 'a' }; let ok;
  for (let i = 0; i < MOST; i++) { [tag, ok] = counted(tag, 20_000); assert.ok(ok); }
  [tag, ok] = counted(tag, 20_001); assert.ok(!ok);
  [tag, ok] = counted(tag, 20_001 + WITHIN_MS); assert.ok(ok); assert.equal(tag.id, 'a');
});
test('names', () => { assert.match('a'.repeat(32), LINE); assert.doesNotMatch('A'.repeat(32), LINE); assert.match('phone-1.x', WHO); assert.doesNotMatch('x y z w', WHO); });
