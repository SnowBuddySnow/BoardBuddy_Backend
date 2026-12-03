const { test } = require('node:test');
const assert = require('node:assert/strict');
const { selectAlert } = require('./discord-failure.cjs');

function fixture(repo, conclusion, jobs, annotations = {}) {
  const full_name = `SnowBuddySnow/${repo}`;
  const context = { repo: { owner: 'SnowBuddySnow', repo }, eventName: 'workflow_run', payload: {
    workflow_run: { id: 42, run_attempt: 2, name: 'BoardBuddy automated recovery',
      conclusion, repository: { full_name }, head_repository: { full_name },
      head_branch: 'main', head_sha: '1234567890abcdef', event: 'schedule' },
  } };
  const github = { rest: { actions: { listJobsForWorkflowRunAttempt: 'jobs' },
    checks: { listAnnotations: async (params) => ({ data: annotations[params.check_run_id] ?? [] }) } },
    paginate: async () => jobs };
  return { github, context };
}

test('recovery alerts use failed target jobs instead of the default main branch', async () => {
  for (const [names, expected] of [
    [['Recover backend (staging)'], 'STG'],
    [['Recover backend (production)'], 'PROD'],
    [['Recover backend (staging)', 'Recover backend (production)'], 'STG+PROD'],
    [['recover (staging)'], 'STG'],
    [['Plan recovery (staging)'], 'STG'],
    [['Plan recovery (scheduled)'], 'RECOVERY'],
  ]) {
    const f = fixture('BoardBuddy_Backend', 'failure', names.map(name => ({ name, conclusion: 'failure' })));
    Object.assign(f.context.payload.workflow_run, { name: 'BoardBuddy automated recovery',
      event: 'schedule', head_branch: 'main' });
    assert.equal((await selectAlert(f.github, f.context)).environment, expected);
  }
});
test('a successful production recovery job does not relabel a failed staging job', async () => {
  const f = fixture('BoardBuddy_Backend', 'failure', [
    { name: 'Recover backend (staging)', conclusion: 'failure' },
    { name: 'Recover backend (production)', conclusion: 'success' },
  ]);
  Object.assign(f.context.payload.workflow_run, { name: 'BoardBuddy automated recovery',
    event: 'schedule', head_branch: 'main' });
  assert.equal((await selectAlert(f.github, f.context)).environment, 'STG');
});
test('successful recovery findings use only the affected target environments', async () => {
  for (const conclusion of ['success', 'neutral']) {
    for (const [affected, expected] of [
      [['staging'], 'STG'], [['production'], 'PROD'], [['staging', 'production'], 'STG+PROD'],
    ]) {
      const f = fixture('BoardBuddy_Backend', conclusion, ['staging', 'production'].map((target, index) => ({
        name: `Recover backend (${target})`, conclusion: 'success',
        check_run_url: `https://api.github.com/repos/SnowBuddySnow/BoardBuddy_Backend/check-runs/${123 + index}`,
      })), Object.fromEntries(['staging', 'production'].map((target, index) => [123 + index,
        affected.includes(target) ? [{ annotation_level: 'warning', message: 'Recovery finding' }] : [],
      ])));
      Object.assign(f.context.payload.workflow_run, { name: 'BoardBuddy automated recovery',
        event: 'schedule', head_branch: 'main' });
      const alert = await selectAlert(f.github, f.context);
      assert.equal(alert.outcome, 'FINDING');
      assert.equal(alert.environment, expected);
    }
  }
});
