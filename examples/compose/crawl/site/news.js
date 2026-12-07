// Adds a link for each news item of news.json, as a page that renders itself does.
fetch('/news.json')
    .then(answer => answer.json())
    .then(items => {
        const list = document.getElementById('news');
        for (const item of items) {
            const link = document.createElement('a');
            link.href = item.url;
            link.textContent = item.title;
            const entry = document.createElement('li');
            entry.appendChild(link);
            list.appendChild(entry);
        }
    });
