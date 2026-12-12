// Telefon uygulaması her sayfa yüklendikten sonra bu betiği çalıştırır.
// Yalnızca sayfada zaten görünen bilgileri toplar. ARANAN: görevin model kodu parçaları (küçük harf).
(function(ARANAN){
  function q(s){return Array.prototype.slice.call(document.querySelectorAll(s));}
  function sade(x){return (x||'').toLowerCase().replace(/[^a-z0-9]/g,'');}
  var ld=q('script[type="application/ld+json"]').map(function(s){return s.textContent;});
  var mn=q('[data-test-id="merchant-name"]').map(function(e){return e.textContent.trim();});
  var mp=q('[data-test-id="price-current-price"]').map(function(e){return e.textContent.trim();});
  var t=document.body?document.body.innerText:'';
  var seen={}, links=[];
  q('a[href]').forEach(function(a){
    var h=a.href; if(!h||seen[h]) return; seen[h]=1;
    var metin=(a.innerText||a.title||a.getAttribute('aria-label')||'').replace(/\s+/g,' ').trim().slice(0,160);
    if(ARANAN.length){
      var s=sade(h+' '+metin), ok=false;
      for(var i=0;i<ARANAN.length;i++){ if(s.indexOf(ARANAN[i])>=0){ok=true;break;} }
      if(!ok) return;
    }
    if(links.length<400) links.push([h,metin]);
  });
  return JSON.stringify({title:document.title, ld:ld, mn:mn, mp:mp, text:t.slice(0,30000), url:location.href, links:links});
})
