import assert from 'node:assert/strict';
import test from 'node:test';
import { reviewMigrations, reviewSchemaMarker } from '../match-review-schema.mjs';

test('provisions review copies in order and accepts an existing marker 12 source', () => {
  const ack = '011-expired-match-acknowledgement.sql';
  const compact = '012-compact-match.sql';
  assert.equal(reviewSchemaMarker, '12');
  assert.deepEqual(reviewMigrations('12'), []);
  assert.deepEqual(reviewMigrations('11'), [compact]);
  assert.deepEqual(reviewMigrations('10'), [ack, compact]);
  assert.deepEqual(reviewMigrations('9'), ['010-computer-job-availability.sql', ack, compact]);
  for (const marker of ['6', '13', '11x']) assert.throws(() => reviewMigrations(marker), /Unsupported/);
});
