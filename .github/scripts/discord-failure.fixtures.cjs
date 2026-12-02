const { test } = require('node:test');
const assert = require('node:assert/strict');
const { selectAlert, makePayload, deliver, run } = require('./discord-failure.cjs');
const webhook = 'https://discord.com/api/webhooks/123/test-token';
function fixture(repo = 'BoardBuddy_Backend', conclusion = 'failure', jobs = []) {
  const full_name = `SnowBuddySnow/${repo}`;
  const context = { repo: { owner: 'SnowBuddySnow', repo }, eventName: 'workflow_run', payload: {
    workflow_run: { id: 42, run_attempt: 2, name: repo === 'BoardBuddy_Web' ? 'Web CI' : 'Backend CI/CD',
      conclusion, repository: { full_name }, head_repository: { full_name },
      head_branch: 'develop', head_sha: '1234567890abcdef', event: 'push' },
  } };
  const calls = [];
  const github = { rest: { actions: { listJobsForWorkflowRunAttempt: 'jobs' }, repos: { listDeploymentStatuses: 'statuses' } },
    paginate: async (method, params) => { calls.push({ method, params }); return jobs; } };
  return { github, context, calls };
}
function deployment(state = 'failure', environment = 'Production', statuses = []) {
  const f = fixture('BoardBuddy_Web', 'failure', statuses);
  f.context.eventName = 'deployment_status';
  f.context.payload = { deployment: { id: 99, environment, creator: { login: 'vercel[bot]' }, sha: 'abc123' },
    deployment_status: { id: 100, state, creator: { login: 'vercel[bot]' } } };
  return f;
}
test('one CI alert for several failing shards, skipped deployment is not a deploy failure', async () => {
  const f = fixture('BoardBuddy_Backend', 'failure', [
    { name: 'Backend Integration Tests (event)', conclusion: 'failure' },
    { name: 'Backend Validation', conclusion: 'failure' },
    { name: 'Build & Deploy', conclusion: 'skipped' },
  ]);
  const alert = await selectAlert(f.github, f.context);
  assert.equal(alert.category, 'CI'); assert.equal(alert.environment, 'STG');
  assert.equal(f.calls.length, 1); assert.equal(f.calls[0].params.attempt_number, 2);
});
test('backend production deployment failure uses DEPLOY', async () => {
  const f = fixture('BoardBuddy_Backend', 'failure', [{ name: 'Build & Deploy', conclusion: 'failure' }]);
  f.context.payload.workflow_run.head_branch = 'main';
  const alert = await selectAlert(f.github, f.context);
  assert.equal(alert.category, 'DEPLOY'); assert.equal(alert.environment, 'PROD');
});
test('web staging timeout uses DEPLOY', async () => {
  const f = fixture('BoardBuddy_Web', 'timed_out', [{ name: 'Deploy and Verify Vercel Staging', conclusion: 'timed_out' }]);
  assert.equal((await selectAlert(f.github, f.context)).category, 'DEPLOY');
});
test('PR failures use PR environment even when their branch is main', async () => {
  const f = fixture(); f.context.payload.workflow_run.event = 'pull_request';
  f.context.payload.workflow_run.head_branch = 'main';
  assert.equal((await selectAlert(f.github, f.context)).environment, 'PR');
});
test('success, cancellation and unknown workflows send nothing', async () => {
  for (const result of ['success', 'cancelled', 'skipped', 'neutral']) {
    const f = fixture('BoardBuddy_Web', result);
    assert.equal(await selectAlert(f.github, f.context), null); assert.equal(f.calls.length, 0);
  }
  const f = fixture(); f.context.payload.workflow_run.name = 'Discord failure alerts';
  assert.equal(await selectAlert(f.github, f.context), null);
});
test('helper CI failures are included', async () => {
  for (const name of ['Validate serverless monitoring', 'DigitalOcean Terraform CI', 'Verify Deployment SSH',
    'BoardBuddy automated recovery']) {
    const f = fixture(); f.context.payload.workflow_run.name = name;
    assert.equal((await selectAlert(f.github, f.context)).category, 'CI');
  }
  const f = fixture('BoardBuddy_Web'); f.context.payload.workflow_run.name = 'Web Browser Compatibility';
  assert.equal((await selectAlert(f.github, f.context)).category, 'CI');
});
test('fork and wrong-repository runs are rejected without API calls', async () => {
  for (const field of ['head_repository', 'repository']) {
    const f = fixture(); f.context.payload.workflow_run[field].full_name = 'attacker/repository';
    assert.equal(await selectAlert(f.github, f.context), null); assert.equal(f.calls.length, 0);
  }
});
test('Vercel production error is a deploy alert without trusting production_environment', async () => {
  const f = deployment('error'); const alert = await selectAlert(f.github, f.context);
  assert.equal(alert.category, 'DEPLOY'); assert.equal(alert.environment, 'PROD');
});
test('Vercel previews, staging, success and user-created statuses are excluded', async () => {
  for (const env of ['Preview', 'staging']) {
    const f = deployment('failure', env); assert.equal(await selectAlert(f.github, f.context), null);
  }
  const f = deployment('success'); assert.equal(await selectAlert(f.github, f.context), null);
  for (const field of ['deployment', 'deployment_status']) {
    const f = deployment(); f.context.payload[field].creator.login = 'attacker';
    assert.equal(await selectAlert(f.github, f.context), null);
  }
});
test('duplicate production failure states do not send a second alert', async () => {
  const f = deployment('error', 'Production', [{ id: 90, state: 'failure' }, { id: 100, state: 'error' }]);
  assert.equal(await selectAlert(f.github, f.context), null);
});
test('payload suppresses mentions, strips markup, bounds metadata and formats KST', () => {
  const body = makePayload({ category: 'CI', service: 'Web', environment: 'PR', scope: '@everyone\n<@123>',
    details: 'x'.repeat(2000), sha: 'abcdef0123456789', result: 'failure', key: 'run 42', url: 'https://github.com' }, new Date('2026-12-01T00:00:00Z'));
  assert.deepEqual(body.allowed_mentions, { parse: [] });
  assert.ok(body.embeds[0].description.length < 400);
  assert.equal(body.embeds[0].fields[2].value, '2026-12-01 09:00:00');
});
test('delivery waits for Discord acceptance and never follows redirects', async () => {
  const f = fixture();
  const body = makePayload(await selectAlert(f.github, f.context));
  await deliver(webhook, body, async (url, init) => {
    assert.equal(new URL(url).search, '?wait=true'); assert.equal(init.redirect, 'error');
    assert.equal(JSON.parse(init.body).thread_name, '[CI FAIL] Backend · STG · run 42, attempt 2');
    assert.equal(init.method, 'POST'); return { ok: true };
  });
});
test('each failure notification creates its own forum post, including reruns and deploy failures', async () => {
  const f = fixture();
  const first = makePayload(await selectAlert(f.github, f.context));
  f.context.payload.workflow_run.run_attempt = 3;
  const rerun = makePayload(await selectAlert(f.github, f.context));
  const d = deployment();
  const deploy = makePayload(await selectAlert(d.github, d.context));
  assert.notEqual(first.thread_name, rerun.thread_name);
  assert.equal(deploy.thread_name, '[DEPLOY FAIL] Web · PROD · deployment 99, status 100');
  for (const body of [first, rerun, deploy]) {
    assert.ok(body.thread_name.length > 0 && body.thread_name.length <= 100);
    assert.ok(!('thread_id' in body));
    assert.equal(body.embeds.length, 1);
  }
});
test('forum post titles stay within Discord limits without splitting Unicode characters', () => {
  const body = makePayload({ category: 'CI', service: 'Web', environment: 'PR',
    key: '🚀'.repeat(90), url: 'https://github.com' });
  assert.equal(Array.from(body.thread_name).length, 100);
  assert.ok(!/[\uD800-\uDBFF]$/.test(body.thread_name));
});
test('rate limits use retry_after, then transient server errors use bounded retry', async () => {
  let calls = 0; const waits = [];
  await deliver(webhook, {}, async () => {
    calls++;
    if (calls === 1) return { ok: false, status: 429, json: async () => ({ retry_after: 0.25 }) };
    return { ok: calls === 3, status: calls === 3 ? 200 : 503 };
  }, async (ms) => waits.push(ms));
  assert.equal(calls, 3); assert.deepEqual(waits, [250, 2000]);
});
test('excessive retry_after fails within the time budget', async () => {
  await assert.rejects(deliver(webhook, {}, async () => ({ ok: false, status: 429, json: async () => ({ retry_after: 60 }) })), /budget/);
});
test('invalid URLs never reach the network', async () => {
  for (const url of ['http://discord.com/api/webhooks/1/token', 'https://evil.test/api/webhooks/1/token', `${webhook}?target=evil`, `${webhook}#fragment`, `https://user:pass@discord.com/api/webhooks/1/token`]) {
    await assert.rejects(deliver(url, {}, async () => { assert.fail('network call'); }));
  }
});
test('network and rejection errors never disclose webhook credentials', async () => {
  let calls = 0;
  await assert.rejects(deliver(webhook, {}, async () => { calls++; throw new Error(webhook); }, async () => {}), (e) => !e.message.includes('test-token'));
  assert.equal(calls, 3);
  calls = 0;
  await assert.rejects(deliver(webhook, {}, async () => { calls++; return { ok: false, status: 401 }; }), /HTTP 401/);
  assert.equal(calls, 1);
});
test('missing webhook is a separate visible notification failure', async () => {
  const f = fixture(); const failures = [];
  await run({ ...f, env: {}, core: { setFailed: (v) => failures.push(v) } });
  assert.match(failures[0], /DISCORD_CI_WEBHOOK_URL/);
});
