// Earthy Minimal theme: System / Light / Dark, persisted.
(function(){var KEY='lights-autosync-theme';var modes=['system','light','dark'];
function stored(){try{var v=localStorage.getItem(KEY);return modes.indexOf(v)>=0?v:'system'}catch(e){return 'system'}}
function apply(m){var r=document.documentElement;if(m==='system'){r.removeAttribute('data-theme')}else{r.setAttribute('data-theme',m)}
var b=document.querySelector('.theme-toggle');if(b){b.textContent='Theme: '+m.charAt(0).toUpperCase()+m.slice(1);b.setAttribute('aria-label','Colour theme: '+m+'. Tap to change.')}}
apply(stored());
document.addEventListener('DOMContentLoaded',function(){apply(stored());
var b=document.querySelector('.theme-toggle');if(!b)return;
b.addEventListener('click',function(){var next=modes[(modes.indexOf(stored())+1)%modes.length];
try{localStorage.setItem(KEY,next)}catch(e){}apply(next)})})})();
