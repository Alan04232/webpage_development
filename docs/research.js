'use strict';

// Only public metadata is requested. API keys and chat history stay out of searches.
async function research(question, library, signal) {
  const code = question.match(/\b[A-Z]{2,6}[- ]?\d{3}[A-Z]?\b/i)?.[0].toUpperCase().replace(/[- ]/g, '');
  const subject = question.replace(/^(please )?(explain|what is|teach me about|teach me|how does|summarize) /i,'')
    .replace(/\b(ktu|pyqs?|previous year question papers?|notes)\b/ig,'').replace(/[?!.]+$/,'').trim().slice(0,100);
  const q = encodeURIComponent(subject.replace(/\b[A-Z]{2,6}[- ]?\d{3}[A-Z]?\b/ig,'').trim());
  const clean = text => String(text || '').replace(/<[^>]*>/g,'').replace(/&amp;|&#038;/g,'&').trim().slice(0,900);
  const jobs = [];
  const ctrl = new AbortController();
  const stop = () => ctrl.abort();
  const timer = setTimeout(stop,7000);
  signal?.addEventListener('abort',stop,{once:true});
  async function get(url) {
    const r = await fetch(url,{signal:ctrl.signal,credentials:'omit',redirect:'error'});
    if (!r.ok) throw Error('No results');
    return r.json();
  }
  async function journal(prefix,label) {
    const data = await get('https://api.crossref.org/works?filter=prefix:'+prefix+'&query.title='+q+'&rows=1&select=title,DOI,abstract');
    const item = data.message.items[0];
    if (!item?.DOI?.startsWith(prefix+'/') || !item.title?.[0]) return [];
    return [{title:label+' · '+clean(item.title[0]),url:'https://doi.org/'+item.DOI,
      excerpt:clean(item.abstract)||'Bibliographic record only'}];
  }
  if (library || code || /\b(ktu|pyqs?)\b/i.test(question)) {
    if (code) jobs.push([{title:'KTU Special · '+code+' past paper finder',
      url:'https://ktuspecial.in/pyq/'+code.toLowerCase()+'/',excerpt:'Search link only. Availability unknown.'}]);
    const term = encodeURIComponent(code || subject);
    if (term) jobs.push(get('https://ktunotes.in/wp-json/wp/v2/search?search='+term+'&per_page=10&_fields=title,url')
      .then(rows=>rows.filter(r=>r.url?.startsWith('https://ktunotes.in/') && /notes|question paper/i.test(r.title))
        .slice(0,5).map(r=>({title:'KTU Notes · '+clean(r.title),url:r.url,excerpt:'Resource title only'}))));
  }
  if (!library && q.length>=3) {
    jobs.push(get('https://en.wikipedia.org/w/api.php?origin=*&action=query&generator=search&gsrnamespace=0&gsrlimit=1&prop=extracts&exintro=1&explaintext=1&exchars=1000&format=json&formatversion=2&gsrsearch='+q)
      .then(data=>data.query.pages.map(page=>({title:'Wikipedia · '+clean(page.title),
        url:'https://en.wikipedia.org/?curid='+Number(page.pageid),excerpt:clean(page.extract)}))));
    jobs.push(journal('10.1109','IEEE via Crossref'),journal('10.1038','Nature Portfolio via Crossref'));
  }
  const results = await Promise.allSettled(jobs);
  clearTimeout(timer);
  signal?.removeEventListener('abort',stop);
  return results.flatMap(r=>r.status==='fulfilled'?r.value:[]);
}
