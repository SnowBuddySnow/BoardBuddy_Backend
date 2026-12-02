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
function recoveryEnvironment(jobs) {
  const targets = new Set();
  for (const job of jobs) {
    const target = /^(?:Recover backend|recover|Plan recovery) \((staging|production)\)$/.exec(job.name ?? '');
    if (target) targets.add(target[1]);
  }
  return ['staging', 'production'].filter((target) => targets.has(target))
    .map((target) => target === 'staging' ? 'STG' : 'PROD').join('+') || 'RECOVERY';
}
const failed = (value) => ['failure', 'timed_out', 'action_required', 'startup_failure'].includes(value);
const clean = (value) => String(value ?? '').replace(/[`*_~<>\[\]\\\r\n]/g, ' ').slice(0, 180);

async function collectFindings(github, repo, jobs, budgetMs = 20000) {
  const deadline = Date.now() + budgetMs;
  const findings = { warnings: 0, errors: 0, checks: [], limited: false };
  const prefix = `https://api.github.com/repos/${repo.owner}/${repo.repo}/check-runs/`;
  const checks = jobs.filter((job) => job.check_run_url?.startsWith(prefix)
    && /^\d+$/.test(job.check_run_url.slice(prefix.length)));
  findings.limited = checks.length > 50;
  for (const job of checks.slice(0, 50)) {
    const counts = { name: job.name, warnings: 0, errors: 0 };
    for (let page = 1; page <= 3; page++) {
      const remaining = deadline - Date.now();
      if (remaining <= 0) throw new Error('Finding inspection exceeded its time budget');
      const { data } = await github.rest.checks.listAnnotations({
        ...repo, check_run_id: Number(job.check_run_url.slice(prefix.length)),
        per_page: 100, page, request: { signal: AbortSignal.timeout(Math.min(10000, remaining)) },
      });
      for (const annotation of data) {
        if (!['warning', 'failure'].includes(annotation.annotation_level)) continue;
        // GitHub runner maintenance notices are not application/security findings.
        if (annotation.annotation_level === 'warning'
          && /^(?:Node\.js \d+ (?:is|actions are) deprecated\b|The following actions use a deprecated Node\.js version\b)/i
            .test((annotation.message ?? '').trim())) continue;
        if (annotation.annotation_level === 'warning') counts.warnings++;
        else counts.errors++;
      }
      if (data.length < 100) break;
      if (page === 3) findings.limited = true;
    }
    findings.warnings += counts.warnings;
    findings.errors += counts.errors;
    if (counts.warnings + counts.errors > 0) findings.checks.push(counts);
  }
  return findings;
}

async function selectAlert(github, context) {
  const config = CONFIG[context.repo.repo];
  if (context.repo.owner !== 'SnowBuddySnow' || !config) return null;
  const payload = context.payload;
  if (context.eventName === 'workflow_run') {
    const run = payload.workflow_run;
    if (!run || (!['success', 'neutral'].includes(run.conclusion) && !failed(run.conclusion))
      || !config.workflows.includes(run.name)) return null;
    if (run.repository?.full_name !== `${context.repo.owner}/${context.repo.repo}`) return null;
    // Reject fork events; no untrusted checkout, cache, artifact, logs or output is consumed.
    if (run.head_repository?.full_name !== run.repository.full_name) return null;
    if (run.event !== 'pull_request' && !['develop', 'main'].includes(run.head_branch)) return null;
    const jobs = await github.paginate(github.rest.actions.listJobsForWorkflowRunAttempt, {
      ...context.repo, run_id: run.id, attempt_number: run.run_attempt, per_page: 100,
    });
    const failures = jobs.filter((job) => failed(job.conclusion));
    const hasFailure = failed(run.conclusion) || failures.length > 0;
    let findings;
    try {
      findings = await collectFindings(github, context.repo, jobs);
    } catch {
      // A Checks API outage must not suppress an already-known workflow failure.
      if (!hasFailure) throw new Error('Unable to inspect workflow findings');
      findings = { warnings: 0, errors: 0, checks: [], unavailable: true };
    }
    if (!hasFailure && findings.warnings + findings.errors === 0) {
      if (findings.limited) throw new Error('Finding inspection exceeded its budget');
      return null;
    }
    const isDeploy = run.name === config.primary && run.event === 'push'
      && ['develop', 'main'].includes(run.head_branch)
      && (failures.some((job) => job.name === config.deploy)
        || (!hasFailure && findings.checks.every((check) => check.name === config.deploy)));
    return {
      category: isDeploy ? 'DEPLOY' : 'CI', service: config.service,
      outcome: hasFailure ? 'FAIL' : 'FINDING', findings,
      environment: run.event === 'pull_request' ? 'PR'
        : run.name === 'BoardBuddy automated recovery' ? recoveryEnvironment(hasFailure ? failures : findings.checks)
        : run.head_branch === 'main' ? 'PROD' : run.head_branch === 'develop' ? 'STG' : 'BRANCH',
      scope: `${run.name} / ${run.head_branch}`, sha: run.head_sha,
      result: hasFailure && !failed(run.conclusion) ? `job failure (workflow ${run.conclusion})` : run.conclusion,
      details: [...new Set([...failures.map((job) => job.name),
        ...findings.checks.map((check) => check.name)])].slice(0, 5).join(', '),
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
  const outcome = alert.outcome ?? 'FAIL';
  const findings = alert.findings;
  const findingFields = findings?.unavailable
    ? [{ name: 'Findings', value: 'Checks API unavailable; workflow failure still reported.' }]
    : findings && findings.warnings + findings.errors > 0
      ? [{ name: 'Findings', value: `${findings.limited ? 'At least ' : ''}${findings.warnings} warning(s), ${findings.errors} error(s). See run for details.` }]
      : [];
  return {
    username: `BoardBuddy ${alert.category}`, allowed_mentions: { parse: [] },
    // A forum webhook creates a fresh post for every failure/finding notification.
    // Never send thread_id: that would append to an existing post instead.
    thread_name: Array.from(`[${alert.category} ${outcome}] ${clean(alert.service)} · ${clean(alert.environment)} · ${clean(alert.key)}`).slice(0, 100).join(''),
    embeds: [{
      title: `[${alert.category} ${outcome}] ${alert.service} · ${alert.environment}`,
      description: `${clean(alert.scope)}\n${clean(alert.details)}`,
      url: alert.url, color: outcome === 'FINDING' ? 16753920 : 15158332,
      fields: [
        { name: 'Result', value: clean(alert.result), inline: true },
        { name: 'Commit', value: clean(alert.sha).slice(0, 12) || 'unknown', inline: true },
        { name: 'KST', value: now.toLocaleString('sv-SE', { timeZone: 'Asia/Seoul' }) },
        ...findingFields,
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
  let alert;
  try {
    alert = await selectAlert(github, context);
  } catch {
    core.setFailed('Unable to inspect Discord alert metadata. Check Actions/Checks read permissions and API availability.');
    return;
  }
  if (!alert) { core.info('No eligible failure or finding notification.'); return; }
  const webhook = alert.category === 'DEPLOY' ? env.DISCORD_DEPLOY_WEBHOOK_URL : env.DISCORD_CI_WEBHOOK_URL;
  if (!webhook) {
    core.setFailed(`Missing DISCORD_${alert.category}_WEBHOOK_URL repository secret; alert was not delivered.`);
    return;
  }
  core.setSecret(webhook);
  try {
    await deliver(webhook, makePayload(alert));
    core.info(`${alert.category} ${alert.outcome ?? 'FAIL'} alert delivered (${alert.key}).`);
  } catch {
    core.setFailed('Discord alert delivery failed. Check webhook configuration, Discord availability and rate limits.');
  }
}
module.exports = { selectAlert, makePayload, deliver, run, collectFindings };
