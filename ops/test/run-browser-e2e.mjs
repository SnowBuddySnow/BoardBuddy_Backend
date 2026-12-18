import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { once } from 'node:events';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { resolve } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

// Accept either the Web app directory or the repository root of the pnpm workspace (apps/web).
const webRoot = resolve(process.argv[2]);
const webDir = existsSync(resolve(webRoot, 'apps/web/package.json')) ? resolve(webRoot, 'apps/web') : webRoot;
const requireFromWeb = createRequire(resolve(webDir, 'package.json'));
const { chromium } = requireFromWeb('playwright');
const fixture = JSON.parse(readFileSync(0, 'utf8'));
const origin = 'http://127.0.0.1:5186';
const api = new URL(fixture.apiOrigin);
const journeys = {
    'event-registration': eventRegistration,
    'crew-invitation': crewInvitation,
    'reservation-waitlist': reservationWaitlist,
};
assert.ok(Object.hasOwn(journeys, fixture.journey), 'Unknown full-stack browser journey');
assert.equal(api.hostname, '127.0.0.1');
assert.equal(api.protocol, 'http:');
assert.ok(api.port && api.origin === fixture.apiOrigin);

const buildDir = mkdtempSync(resolve(tmpdir(), 'boardbuddy-browser-build-'));
const vite = resolve(webDir, 'node_modules/vite/bin/vite.js');
const env = {
    ...process.env,
    VITE_API_BASE_URL: `${api.origin}/api`,
    VITE_OPERATING_MODE_OVERRIDE: 'BOTH',
    VITE_KAKAO_JAVASCRIPT_KEY: '',
    VITE_NAVER_CLIENT_ID: '',
    VITE_GLITCHTIP_DSN: '',
};
let server;
let browser;
const contexts = [];
const serverFailures = [];
try {
    execFileSync(process.execPath, [vite, 'build', '--outDir', buildDir, '--emptyOutDir'], {
        cwd: webDir, env, timeout: 60_000, stdio: ['ignore', 'ignore', 'inherit'],
    });
    server = spawn(process.execPath, [vite, 'preview', '--outDir', buildDir, '--host', '127.0.0.1',
        '--port', '5186', '--strictPort'], { cwd: webDir, env, stdio: ['ignore', 'ignore', 'inherit'] });
    await waitForPreview(server);

    browser = await chromium.launch();
    await journeys[fixture.journey]();
    assert.deepEqual(serverFailures, [], 'Unexpected server errors during browser journey');
} catch (error) {
    await Promise.allSettled(contexts.map((context, index) =>
        context.tracing.stop({ path: `build/browser-e2e/${fixture.journey}-${index + 1}.zip` })));
    throw error;
} finally {
    try {
        await browser?.close();
    } finally {
        if (server && server.exitCode === null && server.signalCode === null) {
            const stopped = once(server, 'exit');
            server.kill();
            await stopped;
        }
        rmSync(buildDir, { recursive: true, force: true });
    }
}

async function openSession(session) {
    const context = await browser.newContext({ timezoneId: 'Asia/Seoul', serviceWorkers: 'block' });
    contexts.push(context);
    context.on('response', response => {
        const url = new URL(response.url());
        if (url.origin === api.origin && response.status() >= 500) serverFailures.push(`${response.request().method()} ${url.pathname}: ${response.status()}`);
    });
    await context.tracing.start({ screenshots: true, snapshots: true });
    await context.route('**/*', route => {
        const requestOrigin = new URL(route.request().url()).origin;
        return requestOrigin === origin || requestOrigin === api.origin ? route.continue() : route.abort();
    });
    await context.addInitScript(({ expectedOrigin, accountId, accessToken, refreshToken }) => {
        if (location.origin !== expectedOrigin || sessionStorage.getItem('boardbuddy-ci-session')) return;
        sessionStorage.setItem('boardbuddy-ci-session', 'seeded');
        localStorage.setItem('accountId', String(accountId));
        localStorage.setItem('accessToken', accessToken);
        localStorage.setItem('autoLogin', 'true');
        if (refreshToken) localStorage.setItem('refreshToken', refreshToken);
    }, { expectedOrigin: origin, ...session });
    const page = await context.newPage();
    page.setDefaultTimeout(10_000);
    page.on('dialog', dialog => dialog.accept());
    await page.clock.setFixedTime(new Date(fixture.clockTime));
    return page;
}

async function eventRegistration() {
    const [host, page] = await Promise.all(fixture.sessions.map(openSession));
    await host.goto(`${origin}/?view=dashboard_event_new`);
    await host.getByRole('heading', { name: '새 이벤트 만들기', exact: true }).waitFor();
    await host.getByRole('button', { name: '크루장 시작 가이드 나중에 보기', exact: true }).click();
    const eventType = host.getByRole('combobox').filter({
        has: host.getByRole('option', { name: '일반 이벤트', exact: true }),
    });
    const organizers = host.getByRole('combobox').filter({
        has: host.getByRole('option', { name: fixture.organizerName, exact: true }),
    });
    if (fixture.hostCrewName) await host.getByText(fixture.hostCrewName, { exact: true }).waitFor();
    else await organizers.selectOption({ label: fixture.organizerName });
    await eventType.selectOption('GENERAL');
    await host.getByPlaceholder('예: Summer Beach Skate & Surf').fill(fixture.eventTitle);
    await host.getByLabel('시작 일시 (한국 시간)', { exact: true }).fill(fixture.eventStartsAt);
    const created = await expectSuccessfulRequest(host, 'POST', '/api/dashboard/events/configurations', () =>
        host.getByRole('button', { name: '준비 중으로 저장하기', exact: true }).click());
    const draft = (await created.json()).data;
    assert.equal(draft.status, 'DRAFT');
    const published = await expectSuccessfulRequest(host, 'PATCH', `/api/dashboard/events/${draft.id}`, () =>
        host.getByRole('button', { name: '모집 오픈', exact: true }).click());
    assert.equal((await published.json()).data.status, 'OPEN');

    const eventPath = `/api/events/${draft.id}`;
    await page.goto(`${origin}/?view=event_detail&eventId=${draft.id}`);
    await page.getByRole('heading', { name: fixture.eventTitle, exact: true }).waitFor();
    const joinButton = page.getByRole('button', { name: '참여 신청하기', exact: true });
    const joined = page.getByText('이 이벤트에 참여하고 있습니다.', { exact: true });

    await joinButton.click();
    await expectSuccessfulRequest(page, 'POST', `${eventPath}/join`, () =>
        page.getByRole('button', { name: '이번만 동의하고 진행', exact: true }).click());
    await joined.waitFor();
    await page.reload();
    await joined.waitFor();

    await expectSuccessfulRequest(page, 'POST', `${eventPath}/cancel`, () =>
        page.getByRole('button', { name: '이벤트에서 나가기', exact: true }).click());
    await joinButton.waitFor();
    await page.reload();
    await joinButton.waitFor();
}

async function crewInvitation() {
    const session = fixture.sessions[0];
    const page = await openSession(session);
    // This view loads the authenticated caller during preview, so refresh may
    // finish before the accept button is available.
    const refreshedResponse = page.waitForResponse(response => matchesRequest(response, 'POST', '/api/auth/refresh'));
    await page.goto(`${origin}/?view=crew_invite#crewInvite=${fixture.invitationToken}`);
    await page.getByText(fixture.crewName, { exact: true }).waitFor();
    assert.equal(new URL(page.url()).hash, '', 'Invitation proof remained in the address');

    const [refreshed, accepted] = await Promise.all([
        refreshedResponse,
        page.waitForResponse(response => matchesRequest(response, 'POST', '/api/crew-invitations/accept') && response.ok()),
        page.getByRole('button', { name: '이 크루에 바로 가입', exact: true }).click(),
    ]);
    assert.ok(refreshed.ok(), `Session refresh returned HTTP ${refreshed.status()}`);
    const receipt = await accepted.json();
    assert.equal(receipt.data.status, 'JOINED');
    const { refreshToken } = (await refreshed.json()).data;
    assert.notEqual(refreshToken, session.refreshToken, 'The server did not rotate the refresh token');

    const joined = page.getByRole('heading', { name: '이제 함께할 수 있어요.', exact: true });
    await joined.waitFor();
    await page.reload();
    await joined.waitFor();
}

async function reservationWaitlist() {
    const [first, second] = await Promise.all(fixture.sessions.map(openSession));
    const [year, month, day] = fixture.date.split('-').map(Number);
    const night = page => page.getByRole('button', { name: `${year}년 ${month}월 ${day}일`, exact: true });
    const confirmed = '예약이 확정되었습니다.';

    async function reserve(page, status) {
        await page.goto(`${origin}/?view=my_reservations`);
        await night(page).click();
        await page.getByRole('checkbox', { name: '숙박일 기준을 확인하고 동의합니다. *', exact: true }).check();
        await page.locator('.reservation-content').getByRole('button', { name: '예약하기', exact: true }).click();
        const result = page.locator('[aria-labelledby="feedback-result-title"]');
        await result.waitFor();
        await result.getByRole('button').first().click();
        await result.waitFor({ state: 'detached' });
        await page.getByText(status, { exact: true }).waitFor();
    }

    await reserve(first, confirmed);
    await reserve(second, '예약 대기 1번입니다.');
    await first.getByRole('button', { name: '예약 취소', exact: true }).click();
    await first.getByRole('alertdialog', { name: '예약을 취소할까요?' }).getByRole('button', { name: '취소하기', exact: true }).click();
    await first.getByText('예약 내역이 없습니다.', { exact: true }).waitFor();
    await second.reload();
    await night(second).click();
    await second.getByText(confirmed, { exact: true }).waitFor();
}

async function waitForPreview(process) {
    for (let attempt = 0; attempt < 100 && process.exitCode === null; attempt++) {
        const response = await fetch(origin, { signal: AbortSignal.timeout(500) }).catch(() => null);
        if (response?.ok) return;
        await delay(100);
    }
    throw new Error('BoardBuddy Web preview did not start on port 5186');
}

function matchesRequest(response, method, path) {
    return response.url() === api.origin + path && response.request().method() === method;
}

async function expectSuccessfulRequest(page, method, path, click) {
    const [response] = await Promise.all([
        page.waitForResponse(response => matchesRequest(response, method, path), { timeout: 15_000 }),
        click(),
    ]);
    assert.ok(response.ok(), `${path} returned HTTP ${response.status()}`);
    return response;
}
