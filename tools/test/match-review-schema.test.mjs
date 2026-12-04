import assert from 'node:assert/strict';
import test from 'node:test';
import { reviewMatchInventory, reviewMigrations, reviewSchemaMarker } from '../match-review-schema.mjs';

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

test('provisioning deletes memberships together with their matches and requires transactional storage', () => {
  const inventory = [
    'ffb_match_recovery', 'ffb_v2_preparation_requests', 'ffb_v2_preparation_invites', 'ffb_prepared_matches',
    'ffb_local_schema', 'ffb_saved_teams', 'ffb_v2_account', 'ffb_v2_identity', 'ffb_v2_account_scope', 'ffb_v2_saved_teams',
  ].map(name => [name, 'InnoDB']);
  inventory.push(['ffb_v2_match_members', 'InnoDB']);
  const { selected, retained } = reviewMatchInventory('7', inventory, { provision: true });
  assert.ok(selected.includes('ffb_v2_match_members'));
  assert.ok(!retained.includes('ffb_v2_match_members'));
  assert.ok(reviewMatchInventory('7', inventory).retained.includes('ffb_v2_match_members'));
  inventory.at(-1)[1] = 'MyISAM';
  assert.throws(() => reviewMatchInventory('7', inventory, { provision: true }), /REVIEW_TABLES_MISMATCH/);
});
