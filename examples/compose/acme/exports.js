// The export job of the Acme stand-in, in nginx's own JavaScript (njs). nginx alone cannot count, and a job needs
// two counts: the jobs made, and how often each one was asked for. Both live in the shared dictionary "exports" of
// nginx.conf, in memory, so a restart of the stand-in starts from no job.
//
//   POST /exports                    202, a new job: {"id": "E-1", "status": "running"}
//   GET  /exports/E-<n>              the job: "running" the first time it is asked for, "done" with its file after
//   GET  /exports/E-<n>/orders.json  the file of a job that is done: every order, a JSON array
//
// A job that was never made, and the file of a job that is not done, are answered 404.

const JOB = /^\/exports\/E-([1-9][0-9]{0,5})(\/orders\.json)?$/;

function create(r) {
    if (r.method !== 'POST') {
        r.headersOut['Allow'] = 'POST';
        r.return(405);
        return;
    }
    const id = 'E-' + ngx.shared.exports.incr('jobs', 1, 0);
    r.headersOut['Content-Type'] = 'application/json';
    r.headersOut['Location'] = '/exports/' + id;
    r.return(202, answer({id: id, status: 'running'}));
}

function job(r) {
    const match = JOB.exec(r.uri);
    const number = match === null ? 0 : Number(match[1]);
    if (r.method !== 'GET' || number === 0 || number > (ngx.shared.exports.get('jobs') || 0)) {
        r.return(404);
        return;
    }
    const id = 'E-' + number;
    if (match[2] !== undefined) {
        // the file, once the job was answered done
        if ((ngx.shared.exports.get('looks:' + id) || 0) < 2) {
            r.return(404);
            return;
        }
        r.internalRedirect('/exports/orders.json');
        return;
    }
    const looks = ngx.shared.exports.incr('looks:' + id, 1, 0);
    r.headersOut['Content-Type'] = 'application/json';
    if (looks === 1) {
        r.return(200, answer({id: id, status: 'running'}));
    } else {
        r.return(200, answer({id: id, status: 'done', file: '/exports/' + id + '/orders.json'}));
    }
}

function answer(value) {
    return JSON.stringify(value, null, 2) + '\n';
}

export default {create, job};
