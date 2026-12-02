// Runs only from the trusted notification workflow revision, never a triggering PR.
const CONFIG = {
  BoardBuddy_Backend: {
    primary: 'Backend CI/CD', deploy: 'Build & Deploy', service: 'Backend',
    workflows: ['Backend CI/CD', 'Validate serverless monitoring', 'DigitalOcean Terraform CI',
      'DigitalOcean Terraform Plan', 'Verify Deployment SSH', 'BoardBuddy incident investigation',
      'BoardBuddy automated recovery'],
  },
  BoardBuddy_Web: {
    primary: 'Web CI', deploy: 'Deploy and Verify Vercel Staging', service: 'Web',
    workflows: ['Web CI', 'Web Browser Compatibility'],
  },
};
const failed = (value) => ['failure', 'timed_out', 'action_required', 'startup_failure'].includes(value);
const clean = (value) => String(value ?? '').replace(/[`*_~<>\[\]\\\r\n]/g, ' ').slice(0, 180);

async function selectAlert(github, context) {
  const config = CONFIG[context.repo.repo];
  if (context.repo.owner !== 'SnowBuddySnow' || !config) return null;
  const payload = context.payload;
  if (context.eventName === 'workflow_run') {
    const run = payload.workflow_run;
    if (!run || !failed(run.conclusion) || !config.workflows.includes(run.name)) return null;
    if (run.repository?.full_name !== `${context.repo.owner}/${context.repo.repo}`) return null;
    // Reject fork events; no untrusted checkout, cache, artifact, logs or output is consumed.
    if (run.head_repository?.full_name !== run.repository.full_name) return null;
    const jobs = await github.paginate(github.rest.actions.listJobsForWorkflowRunAttempt, {
      ...context.repo, run_id: run.id, attempt_number: run.run_attempt, per_page: 100,
    });
    const failures = jobs.filter((job) => failed(job.conclusion));
    const isDeploy = run.name === config.primary && run.event === 'push'
      && ['develop', 'main'].includes(run.head_branch)
      && failures.some((job) => job.name === config.deploy);
    return {
      category: isDeploy ? 'DEPLOY' : 'CI', service: config.service,
      environment: run.event === 'pull_request' ? 'PR'
        : run.head_branch === 'main' ? 'PROD' : run.head_branch === 'develop' ? 'STG' : 'BRANCH',
      scope: `${run.name} / ${run.head_branch}`, sha: run.head_sha,
      result: run.conclusion, details: failures.map((job) => job.name).slice(0, 5).join(', '),
      url: `https://github.com/${context.repo.owner}/${context.repo.repo}/actions/runs/${run.id}/attempts/${run.run_attempt}`,
      key: `run ${run.id}, attempt ${run.run_attempt}`,
    };
  }
  if (context.eventName === 'deployment_status' && context.repo.repo === 'BoardBuddy_Web') {
    const deployment = payload.deployment;
    const status = payload.deployment_status;
    if (deployment?.environment !== 'Production' || deployment.creator?.login !== 'vercel[bot]'
      || status?.creator?.login !== 'vercel[bot]' || !['failure', 'error'].includes(status.state)) return null;
    const statuses = await github.paginate(github.rest.repos.listDeploymentStatuses, {
      ...context.repo, deployment_id: deployment.id, per_page: 100,
    });
    // The first failing status owns this deployment's alert; staging is owned by Actions.
    if (statuses.some((item) => item.id < status.id && ['failure', 'error'].includes(item.state))) return null;
    return {
      category: 'DEPLOY', service: config.service, environment: 'PROD',
      scope: 'Vercel Production', sha: deployment.sha, result: status.state,
      details: 'Vercel reported a failed production deployment.',
      url: `https://github.com/${context.repo.owner}/${context.repo.repo}/deployments`,
      key: `deployment ${deployment.id}, status ${status.id}`,
    };
  }
  return null;
}

function makePayload(alert, now = new Date()) {
  return {
    username: `BoardBuddy ${alert.category}`, allowed_mentions: { parse: [] },
    // A forum webhook creates a fresh post for every eligible failure notification.
    // Never send thread_id: that would append to an existing post instead.
    thread_name: Array.from(`[${alert.category} FAIL] ${clean(alert.service)} · ${clean(alert.environment)} · ${clean(alert.key)}`).slice(0, 100).join(''),
    embeds: [{
      title: `[${alert.category} FAIL] ${alert.service} · ${alert.environment}`,
      description: `${clean(alert.scope)}\n${clean(alert.details)}`,
      url: alert.url, color: 15158332,
      fields: [
        { name: 'Result', value: clean(alert.result), inline: true },
        { name: 'Commit', value: clean(alert.sha).slice(0, 12) || 'unknown', inline: true },
        { name: 'KST', value: now.toLocaleString('sv-SE', { timeZone: 'Asia/Seoul' }) },
      ], footer: { text: clean(alert.key) }, timestamp: now.toISOString(),
    }],
  };
}

async function deliver(webhook, body, fetchImpl = fetch, sleep = (ms) => new Promise((r) => setTimeout(r, ms))) {
  const url = new URL(webhook);
  if (url.protocol !== 'https:' || url.hostname !== 'discord.com' || url.username || url.password
    || url.port || !/^\/api\/webhooks\/\d+\/[A-Za-z0-9_-]+$/.test(url.pathname) || url.search || url.hash) {
    throw new Error('Invalid Discord webhook configuration');
  }
  url.searchParams.set('wait', 'true');
  for (let attempt = 0; attempt < 3; attempt++) {
    let response;
    try {
      response = await fetchImpl(url.toString(), {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
        signal: AbortSignal.timeout(10000), redirect: 'error',
      });
    } catch {
      // Do not include exception text: network errors can contain the secret URL.
      if (attempt === 2) throw new Error('Discord delivery failed (network or timeout)');
      await sleep(1000 * (attempt + 1));
      continue;
    }
    if (response.ok) return;
    if (response.status !== 429 && response.status < 500) throw new Error(`Discord rejected delivery (HTTP ${response.status})`);
    if (attempt === 2) throw new Error(`Discord delivery failed (HTTP ${response.status})`);
    let delay = 1000 * (attempt + 1);
    if (response.status === 429) {
      const data = await response.json().catch(() => ({}));
      const seconds = Number(data.retry_after ?? response.headers.get('retry-after'));
      if (!Number.isFinite(seconds) || seconds < 0 || seconds > 30) throw new Error('Discord retry delay exceeds the delivery budget');
      delay = Math.ceil(seconds * 1000);
    }
    await sleep(delay);
  }
}

async function run({ github, context, core, env = process.env }) {
  const alert = await selectAlert(github, context);
  if (!alert) { core.info('No eligible failure notification.'); return; }
  const webhook = alert.category === 'DEPLOY' ? env.DISCORD_DEPLOY_WEBHOOK_URL : env.DISCORD_CI_WEBHOOK_URL;
  if (!webhook) {
    core.setFailed(`Missing DISCORD_${alert.category}_WEBHOOK_URL repository secret; failure alert was not delivered.`);
    return;
  }
  core.setSecret(webhook);
  try {
    await deliver(webhook, makePayload(alert));
    core.info(`${alert.category} failure alert delivered (${alert.key}).`);
  } catch {
    core.setFailed('Discord failure alert delivery failed. Check webhook configuration, Discord availability and rate limits.');
  }
}
module.exports = { selectAlert, makePayload, deliver, run };
