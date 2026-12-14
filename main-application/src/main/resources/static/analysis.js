import {data, date, escape, formError, money, monthLabel, number, refreshTime, request, title, today} from './workspace-api.js';

const examples = [
    ['Portföy', 'Portföyümüzdeki poliçeleri ve primleri ürün bazında karşılaştır.', 'year'],
    ['Gecikmiş ödemeler', 'Gecikmiş ödemeleri ve tahsilat önceliklerini değerlendir.', 'arrears'],
    ['Hasar dosyaları', 'Hasar dosyalarını, talep tutarlarını ve açık dosyaları incele.', 'year'],
    ['Poliçe yenilemeleri', 'Yenileme dönemi yaklaşan poliçeleri incele.', 'renewals'],
    ['Aylık performans', 'Aylık performansı poliçe, prim, tahsilat ve hasar göstergelerine göre karşılaştır.', 'months']
];

const toolNames = {
    PORTFOLIO: 'Portföy ve prim', PAYMENTS: 'Ödeme ve tahsilat', CLAIMS: 'Hasar dosyaları',
    RENEWALS: 'Poliçe yenileme', MONTHLY: 'Aylık toplu işlem özetleri'
};

const statuses = {
    UNSUPPORTED: 'Bu soru toplu sigorta operasyonu kapsamına girmiyor. Örnek sorulardan birini deneyin.',
    NO_DATA: 'Seçilen tarih ve ürün için yeterli veri bulunamadı. Aylık karşılaştırmada tam aylar ve kayıtlı özetler gerekir.',
    INVALID_REQUEST: 'Geçerli bir tarih aralığı seçin. Aralık en fazla 366 gün içerebilir.',
    INVALID_RESPONSE: 'Yapay zekâ yanıtı verilerle doğrulanamadı. Soruyu daha dar bir kapsamla yeniden deneyin.',
    PROVIDER_FAILURE: 'Yapay zekâ hizmetinden yanıt alınamadı. Biraz sonra yeniden deneyin.',
    DATA_FAILURE: 'Analiz verileri alınamadı. Tarih aralığını daraltıp yeniden deneyin.',
    UNAVAILABLE: 'Yapay zekâ analizi bu ortamda etkin değil.',
    BUSY: 'Analiz hizmeti şu anda meşgul. Biraz sonra yeniden deneyin.'
};

const monetaryMetrics = new Set(['PREMIUM', 'DUE', 'PAID', 'OVERDUE', 'CLAIMED']);
const formatValue = (evidence, value = evidence.value) => monetaryMetrics.has(evidence.metric)
    ? money(value, evidence.currency) : `${number.format(value)} adet`;
const iso = value => value.toISOString().slice(0, 10);

function dateRange(preset) {
    const now = new Date(today() + 'T00:00:00Z');
    const year = now.getUTCFullYear();
    const month = now.getUTCMonth();
    const lastDay = new Date(Date.UTC(year, month, 0));
    if (preset === 'renewals') return [iso(now), iso(new Date(now.getTime() + 30 * 86400000))];
    if (preset === 'arrears') return [iso(new Date(now.getTime() - 364 * 86400000)), iso(now)];
    return [iso(new Date(Date.UTC(year, month - (preset === 'months' ? 3 : 12), 1))), iso(lastDay)];
}

export function renderAnalysis(content, routeSignal) {
    const [from, to] = dateRange('year');
    content.innerHTML = `
    <div class="analysis-workspace">
        <header class="analysis-heading">
            <h1>Akıllı Analiz Merkezi</h1>
            <p>Sigorta operasyonlarını verilerle değerlendirin.</p>
        </header>
        <details class="analysis-controls" open>
            <summary>Analiz kapsamı <span class="analysis-scope-summary"></span></summary>
            <form id="analysis-form" class="analysis-form" novalidate>
                <div class="analysis-presets" role="group" aria-label="Analiz konuları">
                    ${examples.map(([label], index) => `<button type="button" class="analysis-preset"
                        data-example="${index}" aria-pressed="${index === 0}">${label}</button>`).join('')}
                </div>
                <label class="analysis-question" for="analysis-question">
                    Analiz sorusu
                    <textarea id="analysis-question" name="question" rows="2" maxlength="600" required
                        aria-describedby="analysis-hint">${examples[0][1]}</textarea>
                </label>
                <span id="analysis-hint" class="sr-only">Kişisel bilgi girmeyin.</span>
                <div class="analysis-filters">
                    <label>Başlangıç<input type="date" name="from" required max="9998-12-31" value="${from}"></label>
                    <label>Bitiş<input type="date" name="to" required max="9998-12-31" value="${to}"></label>
                    <label>Sigorta ürünü<select name="product">
                        <option value="">Tüm ürünler</option><option value="VEHICLE">Araç</option><option value="HOME">Konut</option>
                    </select></label>
                    <button class="button primary" type="submit" disabled>Analizi başlat</button>
                </div>
            </form>
        </details>
        <div class="analysis-feedback" hidden>
            <div class="analysis-progress">
                <p id="analysis-message" role="status" aria-live="polite"></p>
                <span class="analysis-clock" aria-hidden="true" hidden></span>
            </div>
            <progress class="analysis-progress-bar" max="3" value="0" aria-label="Analiz ilerlemesi" hidden></progress>
            <details class="analysis-log" hidden><summary>İşlem ayrıntıları</summary><ol></ol></details>
        </div>
        <section class="analysis-empty">
            <h2>Analiz sonuçları</h2>
            <p>Bir konu seçin veya kendi sorunuzu yazın. Bulgular ve öneriler burada yer alacak.</p>
        </section>
        <section id="analysis-result" aria-labelledby="analysis-result-title" hidden></section>
    </div>`;
    const form = content.querySelector('#analysis-form');
    const controlsPanel = content.querySelector('.analysis-controls');
    const scopeSummary = content.querySelector('.analysis-scope-summary');
    const feedback = content.querySelector('.analysis-feedback');
    const message = content.querySelector('#analysis-message');
    const activity = content.querySelector('.analysis-log');
    const steps = activity.querySelector('ol');
    const clock = content.querySelector('.analysis-clock');
    const progress = content.querySelector('progress');
    const empty = content.querySelector('.analysis-empty');
    const output = content.querySelector('#analysis-result');
    const submit = form.querySelector('[type=submit]');
    const presets = [...form.querySelectorAll('[data-example]')];

    const notify = (label, error = false) => {
        feedback.hidden = !label && activity.hidden;
        feedback.classList.toggle('analysis-feedback-error', error);
        message.textContent = label;
    };
    const choose = selected => presets.forEach(button => button.setAttribute('aria-pressed', String(button === selected)));
    presets.forEach(button => button.addEventListener('click', () => {
        const [, question, range] = examples[Number(button.dataset.example)];
        [form.elements.from.value, form.elements.to.value] = dateRange(range);
        form.elements.question.value = question;
        choose(button);
    }));
    form.elements.question.addEventListener('input', () => choose(presets.find(button =>
        examples[Number(button.dataset.example)][1] === form.elements.question.value.trim())));

    function addStep(step) {
        const label = stepLabel(step);
        if (label) {
            const item = document.createElement('li');
            item.textContent = label;
            steps.append(item);
            activity.hidden = false;
        }
        if (step.stage === 'ANALYSIS_STARTED') notify('Veriler inceleniyor…');
        if (step.stage === 'FINDINGS_STARTED') {
            progress.value = 1;
            notify('Bulgular değerlendiriliyor…');
        }
        if (step.stage === 'REPORTING_STARTED') {
            progress.value = 2;
            notify('Yönetim özeti hazırlanıyor…');
        }
    }

    data('/api/analysis/status', undefined, {signal: routeSignal}).then(result => {
        if (!routeSignal.aborted) {
            submit.disabled = !result.available;
            if (!result.available) notify(statuses.UNAVAILABLE, true);
        }
    }).catch(() => { if (!routeSignal.aborted) notify(statuses.PROVIDER_FAILURE, true); });

    form.addEventListener('submit', async event => {
        event.preventDefault();
        if (submit.disabled) return;
        const validation = formError(form);
        const values = Object.fromEntries(new FormData(form));
        if (validation || values.from > values.to) {
            notify(validation || 'Başlangıç tarihi bitiş tarihinden sonra olamaz.', true);
            return;
        }
        const selected = presets.find(button => button.getAttribute('aria-pressed') === 'true');
        const label = selected ? examples[Number(selected.dataset.example)][0] : 'Özel analiz';
        const controls = [...form.elements];
        controls.forEach(control => { control.disabled = true; });
        submit.textContent = 'Analiz sürüyor…';
        steps.replaceChildren();
        activity.hidden = true;
        activity.open = false;
        progress.hidden = false;
        progress.value = 0;
        output.hidden = true;
        empty.hidden = true;
        clock.hidden = false;
        const started = performance.now();
        const tick = () => { clock.textContent = `${number.format(Math.floor((performance.now() - started) / 1000))} sn`; };
        tick();
        const timer = setInterval(tick, 1000);
        notify('Analiz başlatılıyor…');
        try {
            const response = await request('/api/analysis', {...values, product: values.product || null}, {signal: routeSignal});
            await events(response, (eventName, body) => {
                if (eventName === 'step') addStep(body);
                if (eventName !== 'result') return;
                if (body.status !== 'COMPLETED') {
                    notify(statuses[body.status] || statuses.INVALID_RESPONSE, true);
                    return;
                }
                showReport(output, body, label);
                scopeSummary.textContent = label;
                controlsPanel.open = false;
                notify('');
                output.querySelector('h2').focus();
            });
        } catch {
            if (!routeSignal.aborted) notify(statuses.PROVIDER_FAILURE, true);
        } finally {
            clearInterval(timer);
            progress.hidden = true;
            clock.hidden = true;
            controls.forEach(control => { control.disabled = false; });
            submit.textContent = 'Analizi başlat';
        }
    });
}

function stepLabel(step) {
    const stages = {
        ANALYSIS_STARTED: 'Operasyon Analiz Ajanı çalışmaya başladı.',
        TOOL_STARTED: `${toolNames[step.tool]} verileri isteniyor.`,
        TOOL_COMPLETED: `${toolNames[step.tool]} verileri alındı.`,
        FINDINGS_STARTED: 'Toplanan veriler değerlendiriliyor.',
        ANALYSIS_VALIDATED: 'Bulgular doğrulandı ve raporlama için aktarıldı.',
        REPORTING_STARTED: 'Raporlama Ajanı yönetim özetini hazırlıyor.',
        REPORTING_COMPLETED: 'Yönetim özeti doğrulandı.',
        RETRY: 'İşlem yeniden deneniyor.'
    };
    return stages[step.stage] || '';
}

async function events(response, onEvent) {
    const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
    let buffer = '';
    let completed = false;
    try {
        for (;;) {
            const {value, done} = await reader.read();
            if (done) break;
            buffer += value;
            const blocks = buffer.split(/\r?\n\r?\n/);
            buffer = blocks.pop();
            for (const block of blocks) {
                const lines = block.split(/\r?\n/);
                const event = lines.find(line => line.startsWith('event:'))?.slice(6).trim();
                const content = lines.filter(line => line.startsWith('data:')).map(line => line.slice(5)).join('\n');
                if (event && content) onEvent(event, JSON.parse(content));
                if (event === 'result') completed = true;
            }
        }
    } finally {
        reader.releaseLock();
    }
    if (!completed) throw new Error('Incomplete analysis');
}

const period = item => `${date(item.from)} – ${date(item.to)}`;
const evidencePeriod = item => item.source === 'MONTHLY'
    ? monthLabel(new Date(`${item.from}T00:00:00Z`)) : period(item);
const samePeriod = (item, scope) => item.from === scope.from && item.to === scope.to;
const findingLink = finding => `<a href="#analysis" data-finding="${finding}">Bulgu ${escape(number.format(finding))}</a>`;

function measureContext(item, scope, multipleCurrencies) {
    return [
        item.product && item.product !== scope.product ? title(item.product) : '',
        item.from && !samePeriod(item, scope) ? evidencePeriod(item) : '',
        multipleCurrencies && !monetaryMetrics.has(item.metric) ? item.currency : ''
    ].filter(Boolean).join(' · ');
}

function kpis(items, scope, portfolio) {
    const groups = new Map();
    const mixedCurrencies = new Set(items.map(item => item.currency)).size > 1;
    for (const item of items) {
        const key = portfolio ? item.currency : '';
        if (!groups.has(key)) groups.set(key, []);
        groups.get(key).push(item);
    }
    return [...groups].map(([currency, entries]) => {
        const indicators = entries.map(item => {
            const context = measureContext(item, scope, !portfolio && mixedCurrencies);
            return `<div><dt>${escape(item.label)}</dt>
                <dd>${escape(formatValue(item, portfolio ? item.total : item.value))}</dd>
                ${context ? `<dd class="analysis-kpi-context">${escape(context)}</dd>` : ''}</div>`;
        }).join('');
        return `<div>${groups.size > 1 ? `<p class="analysis-currency-heading">${escape(currency)}</p>` : ''}
            <dl class="analysis-kpis" aria-label="${currency ? `Portföy göstergeleri (${escape(currency)})` : 'Öne çıkan göstergeler'}">
            ${indicators}</dl></div>`;
    }).join('');
}

function recommendationList(priorities) {
    const groups = new Map();
    for (const priority of priorities) {
        const key = JSON.stringify([priority.risk, priority.recommendation]);
        if (!groups.has(key)) groups.set(key, {priority, findings: new Set(), ids: []});
        const group = groups.get(key);
        group.findings.add(priority.finding);
        if (priority.id != null) group.ids.push(priority.id);
    }
    return [...groups.values()].map(({priority, findings, ids}) => `<li data-priority-ids="${escape(ids.join(' '))}">
        <h4>${escape(priority.risk)}</h4><p>${escape(priority.recommendation)}</p>
        <div class="analysis-finding-links">${[...findings].map(findingLink).join('')}</div>
    </li>`).join('');
}

function showReport(output, report, label) {
    const metrics = new Map();
    for (const {evidence, comparison} of report.findings) {
        for (const entry of [evidence, comparison]) {
            if (entry && !metrics.has(entry.id)) metrics.set(entry.id, entry);
        }
    }
    const portfolio = report.portfolioMetrics || [];
    const scope = report.scope;
    const indicators = portfolio.length ? kpis(portfolio, scope, true)
        : kpis(report.findings.slice(0, 3).map(({evidence}) => evidence), scope, false);
    const comparisonPoints = portfolio.filter(item => ['POLICIES', 'PREMIUM'].includes(item.metric)
            && item.vehicle != null && item.home != null)
        .flatMap(item => [
            {...item, source: 'PORTFOLIO', from: scope.from, to: scope.to, product: 'VEHICLE', value: item.vehicle},
            {...item, source: 'PORTFOLIO', from: scope.from, to: scope.to, product: 'HOME', value: item.home}
        ]);
    const otherPoints = [...metrics.values()].filter(item => !comparisonPoints.some(point =>
        point.source === item.source && point.metric === item.metric && point.currency === item.currency
        && point.from === item.from && point.to === item.to));
    const charts = comparisonCharts(comparisonPoints, scope, portfolio.length)
        + comparisonCharts(otherPoints, scope, 2);
    const multipleCurrencies = new Set([...portfolio, ...metrics.values()].map(item => item.currency)).size > 1;
    const hasMonthlyData = [...metrics.values()].some(item => item.source === 'MONTHLY');
    const findings = report.findings.map(({finding, evidence, comparison, difference}) => {
        const sharedProduct = comparison?.product === evidence.product && evidence.product !== scope.product;
        const findingScope = sharedProduct ? {...scope, product: evidence.product} : scope;
        const measure = (item, label = measureContext(item, findingScope, multipleCurrencies), value = item.value, showRefresh = true) => `
            <div><dt${label ? '' : ' class="sr-only"'}>${escape(label || 'Değer')}</dt>
                <dd>${escape(formatValue(item, value))}</dd>
                ${showRefresh && item.source === 'MONTHLY'
                    ? `<dd class="analysis-evidence-context">Son yenileme: ${escape(refreshTime(item.refreshedAt))}</dd>` : ''}</div>`;
        return `
        <li id="analysis-finding-${finding}" class="analysis-evidence-row" tabindex="-1">
            <div><h4>${escape(evidence.label)}</h4>
                ${sharedProduct ? `<p class="analysis-evidence-context">${escape(title(evidence.product))}</p>` : ''}</div>
            <dl class="analysis-observations">${measure(evidence)}
                ${comparison ? measure(comparison) + measure(evidence, 'Fark', difference, false) : ''}
            </dl>
        </li>`;
    }).join('');
    output.innerHTML = `
        <header class="analysis-report-heading">
            <div><h2 id="analysis-result-title" tabindex="-1">Yönetim özeti</h2>
                <p>${escape(label)} · ${escape(period(report.scope))} ·
                    ${report.scope.product ? escape(title(report.scope.product)) : 'Tüm ürünler'}</p></div>
        </header>
        ${hasMonthlyData ? '<p class="subtitle">Aylık bulgular son başarılı toplu işlemden alınır. Canlı kayıtlar değişmiş olabilir. Yenileme saatleri Türkiye saatidir.</p>' : ''}
        <div class="analysis-kpi-groups">${indicators}</div>
        <div class="analysis-report-grid${charts ? '' : ' analysis-report-grid-single'}">
            ${charts ? `<section class="analysis-report-panel" aria-labelledby="analysis-charts-title">
                <h3 id="analysis-charts-title">Karşılaştırmalar</h3>
                <div class="analysis-charts">${charts}</div>
            </section>` : ''}
            <section class="analysis-report-panel analysis-actions" aria-labelledby="analysis-actions-title">
                <h3 id="analysis-actions-title">Öncelikli adımlar</h3>
                <ol class="analysis-priorities">${recommendationList(report.priorities)}</ol>
            </section>
        </div>
        <section class="analysis-report-panel analysis-evidence" aria-labelledby="analysis-findings-title">
            <div class="analysis-evidence-heading"><h3 id="analysis-findings-title">Bulgular</h3>
                <p>${hasMonthlyData ? 'Analiz tarihi' : 'Durum tarihi'} ${escape(date(report.scope.asOf))}</p></div>
            <ul class="analysis-evidence-list">${findings}</ul>
        </section>`;
    output.querySelectorAll('[data-finding]').forEach(link => link.addEventListener('click', event => {
        event.preventDefault();
        output.querySelector(`#analysis-finding-${link.dataset.finding}`)?.focus();
    }));
    output.hidden = false;
}

function comparisonCharts(evidence, scope, limit) {
    const groups = new Map();
    for (const item of evidence) {
        const prefix = [item.source, item.metric, item.currency].join('|');
        for (const [dimension, key] of [['product', `${item.from}|${item.to}`], ['period', item.product]]) {
            const id = `${prefix}|${dimension}|${key}`;
            if (!groups.has(id)) groups.set(id, {dimension, points: new Map()});
            groups.get(id).points.set(dimension === 'product' ? item.product : `${item.from}|${item.to}`, item);
        }
    }
    const mixedCurrencies = new Set(evidence.map(item => item.currency)).size > 1;
    return [...groups.values()].filter(group => group.points.size > 1).slice(0, limit).map(({dimension, points}) => {
        const items = dimension === 'product' ? ['VEHICLE', 'HOME'].map(product => points.get(product))
            : [...points.values()].sort((left, right) => left.from.localeCompare(right.from));
        const quantities = items.map(item => Number(item.value));
        if (quantities.some(value => !Number.isFinite(value) || value < 0)) return '';
        const max = Math.max(...quantities);
        const first = items[0];
        const context = [
            dimension === 'product' && !samePeriod(first, scope) ? evidencePeriod(first) : '',
            dimension === 'period' && first.product !== scope.product ? title(first.product) : '',
            mixedCurrencies ? first.currency : ''
        ].filter(Boolean).join(' · ');
        return `<figure class="analysis-chart">
            <figcaption><h4>${escape(first.label)}</h4>
                ${context ? `<p class="quiet">${escape(context)}</p>` : ''}</figcaption>
            <ul>${items.map((item, index) => `<li>
              <span>${escape(dimension === 'product' ? title(item.product) : evidencePeriod(item))}</span>
              <strong>${escape(formatValue(item))}</strong>
              <span class="analysis-bar-track" aria-hidden="true"><span class="analysis-bar"
                style="--analysis-bar-width:${max ? quantities[index] / max * 100 : 0}%"></span></span>
            </li>`).join('')}</ul></figure>`;
    }).join('');
}
