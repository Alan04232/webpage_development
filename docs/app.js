'use strict';
const $ = id => document.getElementById(id);
const icons = {
  download:'M12 3v12m-5-5 5 5 5-5M4 15v5h16v-5',
  settings:'M9 4l1-2h4l1 2 2 1 3 0 2 4-2 2v2l2 2-2 4h-3l-2 1-1 2h-4l-1-2-2-1H4l-2-4 2-2v-2L2 9l2-4h3Z M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0',
  book:'M12 6Q7 3 2 5v14q5-2 10 1 5-3 10-1V5q-5-2-10 1v14',
  cap:'M1 9l11-6 11 6-11 6ZM5 12v5q7 6 14 0v-5m3-2v7',
  pencil:'M4 16 17 3q4-2 4 4L8 20l-6 2ZM14 6l4 4',
  arrow:'M3 12h17m-7-7 7 7-7 7',up:'M5 19 19 5M6 5h13v13',
  sound:'M2 9h5l6-5v16l-6-5H2ZM17 8q4 4 0 8M20 5q6 7 0 14'
};
document.querySelectorAll('[data-icon]').forEach(el => {
  el.outerHTML = '<svg aria-hidden="true" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="'+icons[el.dataset.icon]+'"/></svg>';
});

const samples = [
  [
    ['What is a black hole?', 'Imagine squeezing a star into a tiny region. If enough mass is packed into a small enough space, a boundary forms beyond which even light cannot escape.', 'That boundary is the event horizon.', ['Massive stellar core','Collapse','Black hole']],
    ['How can we see one?', 'Gas falling toward a black hole heats up and glows before crossing the horizon. Against that glow, the black hole casts a dark shadow.', 'We see the effects on nearby matter and light.'],
    ['Check your intuition', 'Suppose the Sun instantly became a black hole of the same mass. Would Earth spiral inward? Try answering before you continue.', 'Hint: Think about mass and distance.'],
    ['The orbit stays the same', 'At Earth’s distance, the gravitational pull would remain the same. Earth would keep orbiting, though it would lose sunlight.', 'Same mass + same distance → same pull']
  ],[
    ['How do plants make food?', 'Plants use light energy to turn carbon dioxide and water into sugars. Chlorophyll, the green pigment in chloroplasts, captures the light.', 'Photosynthesis stores energy in chemical bonds.', ['Light','Chloroplast','Stored energy']],
    ['Where does oxygen come from?', 'Light powers the splitting of water. Oxygen is released, and energy carriers help the plant build sugars from carbon dioxide.', '6 CO₂ + 6 H₂O + light → C₆H₁₂O₆ + 6 O₂'],
    ['Trace the carbon', 'A tree gains mass as its trunk grows. Where does most of the carbon in the wood come from?', 'Air, soil or water?'],
    ['From the air', 'Leaves take in carbon dioxide through tiny pores. Plants use its carbon to make sugars, which can become cellulose in wood.', 'Carbon follows this path', ['CO₂','Sugar','Cellulose']]
  ],[
    ['What makes an equation quadratic?', 'The highest power of x is two. Its graph is a parabola. Solving the equation means finding where the graph meets the x-axis.', 'ax² + bx + c = 0,  a ≠ 0'],
    ['Factor an example', 'For x² − 5x + 6, find two numbers whose product is 6 and whose sum is −5. They are −2 and −3.', 'x² − 5x + 6 = (x − 2)(x − 3)'],
    ['Find the roots', 'A product is zero if either factor is zero. Set each factor equal to zero. What two values of x work?', '(x − 2)(x − 3) = 0'],
    ['Check both solutions', 'Substitute each root into the original equation. For 2 we get 4 − 10 + 6 = 0. For 3 we get 9 − 15 + 6 = 0.', 'x = 2  or  x = 3']
  ]
];
const modes = [...$('modes').children];
let mode = 0, key = '', model = 'openrouter/free', pending = false;
let steps = [], index = 0, request;
const prompt = $('question');
const dialog = $('config');
const statusLine = $('status');
const teachLabel = $('teach').innerHTML;
const voiceLabel = $('listen').innerHTML;
const speech = window.speechSynthesis;
$('listen').hidden = !speech;
function stopVoice() {
  speech?.cancel();
  $('listen').innerHTML = voiceLabel;
}
$('listen').onclick = () => {
  if (speech.speaking) return stopVoice();
  const utterance = new SpeechSynthesisUtterance($('board').innerText);
  utterance.onend = utterance.onerror = () => { $('listen').innerHTML = voiceLabel; };
  $('listen').textContent = 'Stop reading';
  speech.speak(utterance);
};
function placeholder() {
  prompt.placeholder = steps.length ? 'Ask a follow-up or try an answer…' :
    ['Ask a question or enter a topic…','Which exam or chapter are you studying?','Paste the problem you’re stuck on…'][mode];
}
modes.forEach((button,i) => button.onclick = () => {
  mode = i;
  modes.forEach(b => b.setAttribute('aria-pressed',String(b===button)));
  placeholder();
  prompt.focus();
});

function append(parent, tag, value) {
  const el = document.createElement(tag);
  el.textContent = value;
  parent.append(el);
  return el;
}
function draw(i) {
  stopVoice();
  index = i;
  $('lesson').hidden = false;
  $('intro').hidden = $('examples').hidden = true;
  const [title, explanation, note, diagram] = steps[i];
  const board = $('board');
  board.replaceChildren();
  append(board,'h2',title);
  append(board,'p',explanation);
  if (note) append(board,'strong',note);
  if (diagram?.length) {
    const flow = append(board,'div','');
    flow.className = 'flow';
    diagram.forEach((label,j) => {
      if (j) flow.append('→');
      append(flow,'span',label);
    });
  }
  $('progress').textContent = 'Step '+(i+1)+' of '+steps.length;
  $('prev').disabled = !i;
  $('next').textContent = i+1 === steps.length ? 'Review ↺' : 'Next step →';
  placeholder();
  scrollTo(0,0);
}
$('prev').onclick = () => draw(index-1);
$('next').onclick = () => draw((index+1)%steps.length);
[...$('cards').children].forEach((btn,i) => btn.onclick = () => {
  cancel();
  steps = samples[i].slice();
  draw(0);
});
function cancel() {
  request?.abort();
  request = null;
  $('teach').innerHTML = teachLabel;
  prompt.required = true;
  statusLine.textContent = '';
}
$('home').onclick = $('back').onclick = () => {
  cancel();
  stopVoice();
  steps = [];
  prompt.value = '';
  placeholder();
  $('intro').hidden = $('examples').hidden = false;
  $('lesson').hidden = true;
};
function configure(resume) {
  pending = resume;
  $('key').value = key;
  $('model').value = model;
  $('key').required = resume;
  $('config').returnValue = 'cancel';
  dialog.showModal();
  $('key').focus();
}
$('settings').onclick = () => configure(false);
dialog.onclose = () => {
  if (dialog.returnValue === 'forget') {
    key = '';
    cancel();
    statusLine.textContent = 'Key removed.';
  }
  if (dialog.returnValue === 'save') {
    key = $('key').value.trim();
    model = $('model').value.trim() || 'openrouter/free';
    statusLine.textContent = 'Settings saved for this tab.';
    if (pending && key) $('composer').requestSubmit();
  }
  $('key').value = '';
};

function parseLesson(text) {
  if (!text?.trim()) throw Error('Empty response. Try again or select a different model.');
  const clean = text.trim().replace(/^\x60{3}(?:json)?\s*|\s*\x60{3}$/gi,'');
  let parsed;
  try { parsed = JSON.parse(clean); }
  catch {
    if (/^[{[]/.test(clean)) throw Error('Incomplete lesson. Try a narrower question or another model.');
    return [['Explanation',clean]];
  }
  const items = parsed?.steps;
  if (!Array.isArray(items) || !items.length || !items.every(s => typeof s?.explanation === 'string' && s.explanation.trim()))
    throw Error('Unexpected lesson format. Try another model.');
  return items.map(s => [String(s.title || 'Explanation'), s.explanation, String(s.note || ''),
    Array.isArray(s.diagram) ? s.diagram.filter(v=>typeof v==='string').slice(0,5) : []]);
}

prompt.onkeydown = event => {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    if (!request) $('composer').requestSubmit();
  }
};
$('composer').onsubmit = async event => {
  event.preventDefault();
  if (request) return cancel();
  const question = prompt.value.trim();
  if (!question) return prompt.focus();
  if (!key) return configure(true);
  stopVoice();
  const controller = request = new AbortController();
  const timeout = setTimeout(()=>controller.abort(),90000);
  prompt.required = false;
  $('teach').textContent = 'Stop';
  statusLine.textContent = 'Preparing your lesson…';
  const instructions = [
    'Teach from first principles with a worked example and a final comprehension question.',
    'Review key ideas, a common mistake and a practice problem. Put its solution on a separate last step.',
    'Coach with one hint and a guiding question. Do not give the final answer.'
  ][mode];
  const context = steps.slice(0,index+1).slice(-6).map(step => ({question:step.question,board:step}));
  try {
    const response = await fetch('https://openrouter.ai/api/v1/chat/completions',{
      method:'POST',redirect:'error',signal:controller.signal,
      headers:{'Content-Type':'application/json',Authorization:'Bearer '+key},
      body:JSON.stringify({model,max_tokens:3000,messages:[
        {role:'system',content:'You are a patient whiteboard tutor. Respond in the language of the question. '+instructions+
          ' Answer follow-ups directly. Return only valid JSON with 1 to 5 steps like {"steps":[{"title":"Short heading","explanation":"Brief explanation","note":"Key idea or plain Unicode equation","diagram":["Cause","Effect"]}]}. Omit diagram unless a flow helps. No markdown or LaTeX.'},
        {role:'user',content:JSON.stringify({recentBoard:context,question})}
      ]})
    });
    const errors = {401:'Check your OpenRouter key in Settings.',402:'Insufficient credits. Try openrouter/free.',429:'Rate limit reached. Wait or choose another model.',503:'No provider available. Try another model.'};
    if (!response.ok) throw Error(errors[response.status] || 'OpenRouter error '+response.status+'. Check your model and key.');
    const data = await response.json();
    const lesson = parseLesson(data.choices?.[0]?.message?.content);
    if (request !== controller) return;
    const start = steps.length;
    lesson.forEach(step => { step.question = question; });
    steps.push(...lesson);
    if (prompt.value.trim() === question) prompt.value = '';
    statusLine.textContent = '';
    draw(start);
  } catch(error) {
    if (request === controller) statusLine.textContent = controller.signal.aborted ? 'Request timed out. Please retry.' : error.message;
  } finally {
    clearTimeout(timeout);
    if (request === controller) {
      request = null;
      prompt.required = true;
      $('teach').innerHTML = teachLabel;
    }
  }
};
