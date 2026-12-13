// The busy answer of the Acme stand-in, in nginx's own JavaScript (njs), for Being gentle with hosts
// (docs/user/limits.md). nginx alone cannot count, and the answer depends on how often /reports was asked for. The
// count lives in the shared dictionary "limits" of nginx.conf, in memory, so a restart of the stand-in starts it anew.
//
//   GET /reports   the first ask of each pair: 429 with Retry-After: 3; the second: 200, the daily reports
//
// So every run of a specification that reads /reports once meets one busy answer, and its second try gets the
// reports.

function reports(r) {
    if (r.method !== 'GET') {
        r.headersOut['Allow'] = 'GET';
        r.return(405);
        return;
    }
    const asks = ngx.shared.limits.incr('reports', 1, 0);
    if (asks % 2 === 1) {
        r.headersOut['Content-Type'] = 'application/json';
        r.headersOut['Retry-After'] = '3';
        r.return(429, '{"error":"slow_down"}\n');
        return;
    }
    r.internalRedirect('/reports/daily.json');
}

export default {reports};
