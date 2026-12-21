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
  // Karşılaştırma sitelerinde "Mağazaya Git / Siteye Git" düğmeleri: hedef adres düğmenin
  // href'inde ya da data-* özniteliklerinde durur.
  var git=[];
  q('a,button,[role="button"],[data-url],[data-href],[data-link]').forEach(function(e){
    var m=(e.innerText||'').replace(/\s+/g,' ').trim();
    if(!/(mağazaya git|siteye git|satıcıya git|mağazaya git|satın al|ürüne git)/i.test(m) && !e.getAttribute('data-url') && !e.getAttribute('data-href') && !e.getAttribute('data-link')) return;
    if(git.length>=60) return;
    var at={}; for(var i=0;i<e.attributes.length;i++){var a=e.attributes[i]; if(a.value&&a.value.length<600) at[a.name]=a.value;}
    var kap=e.closest('li,article,tr,[class*="offer"],[class*="Offer"],[class*="seller"],[class*="row"]')||e.parentElement;
    git.push({m:m.slice(0,60), at:at, a:(e.closest('a')||{}).href||'', kap:kap?(kap.innerText||'').replace(/\s+/g,' ').trim().slice(0,240):'', html:kap?kap.outerHTML.slice(0,700):''});
  });
  // Numara / beden düğmeleri (ayakkabı, giyim): yalnızca numara/beden seçicisinin içindeki, metni numara olan
  // seçenekler ve tükenmiş olup olmadıkları. En az 3 seçenek yoksa seçici sayılmaz.
  var BEDEN=/^(\d{2}(?:[.,]5)?|\d{2}\s?[\/-]\s?\d{2}|XXS|XS|S|M|L|XL|XXL|XXXL|2XL|3XL|4XL)$/i;
  var beden=[], gor={};
  q('button,li,label,option,a,span,div,[role="radio"],[role="option"]').forEach(function(e){
    if(beden.length>=60||e.children.length>2) return;
    var t=(e.innerText||e.textContent||'').replace(/\s+/g,' ').trim();
    if(!t||t.length>8||!BEDEN.test(t)) return;
    var kap=e.closest('[class*="size"],[class*="Size"],[class*="beden"],[class*="Beden"],[class*="numara"],[class*="Numara"],[class*="variant"],[class*="Variant"],[data-size],[id*="size"],[id*="Size"],[id*="beden"],select');
    if(!kap||gor[t]) return; gor[t]=1;
    var c=String((e.className&&e.className.baseVal!==undefined)?e.className.baseVal:(e.className||''))+' '+String((e.parentElement&&e.parentElement.className)||'');
    var yok=!!(e.disabled||e.getAttribute('aria-disabled')==='true'||e.hasAttribute('disabled')||
      /disabled|passive|soldout|sold-out|out-of-stock|outofstock|unavailable|no-stock|nostock|t[uü]kendi|notavailable|inactive/i.test(c));
    beden.push({t:t,yok:yok});
  });
  if(beden.length<3) beden=[];
  // Ürün fotoğrafı (kartlarda küçük resim için): og:image / twitter:image
  var img='';
  ['meta[property="og:image"]','meta[name="og:image"]','meta[name="twitter:image"]','meta[property="og:image:secure_url"]'].forEach(function(s){
    if(img) return; var e=document.querySelector(s); if(e&&e.content) img=e.content;
  });
  if(img){ try{ img=new URL(img, location.href).href; }catch(e){} }
  return JSON.stringify({title:document.title, ld:ld, mn:mn, mp:mp, text:t.slice(0,30000), url:location.href, links:links, git:git, img:img, beden:beden});
})
