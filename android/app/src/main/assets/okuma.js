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
    if(!kap){ // kutu adı yoksa: en az 3 numara kardeşi olan öğe (idefix gibi numara bağlantıları)
      var say=function(c){ if(!c) return 0; var n=0; for(var i=0;i<c.children.length&&i<80;i++){ if(BEDEN.test((c.children[i].innerText||'').replace(/\s+/g,' ').trim())) n++; } return n; };
      var p1=e.parentElement; if(say(p1)>=3||say(p1&&p1.parentElement)>=3||say(p1&&p1.parentElement&&p1.parentElement.parentElement)>=3) kap=p1;
    }
    if(!kap||gor[t]) return; gor[t]=1;
    var c=String((e.className&&e.className.baseVal!==undefined)?e.className.baseVal:(e.className||''))+' '+String((e.parentElement&&e.parentElement.className)||'');
    var yok=!!(e.disabled||e.getAttribute('aria-disabled')==='true'||e.hasAttribute('disabled')||
      /disabled|passive|soldout|sold-out|out-of-stock|outofstock|unavailable|no-stock|nostock|t[uü]kendi|notavailable|inactive/i.test(c));
    beden.push({t:t,yok:yok});
  });
  if(beden.length<3) beden=[];
  // Numara başına fiyat ve stok: sayfanın kendi verisindeki varyant listesi (Trendyol, Hepsiburada ve benzerleri).
  // Her numaranın fiyatı, numara seçilmeden de buradan okunur.
  var bedenFiyat=[];
  try{
    var SAYI=/^\d{2}(?:[.,]5)?$|^\d{2}\s?[\/-]\s?\d{2}$|^(XXS|XS|S|M|L|XL|XXL|XXXL|2XL|3XL|4XL)$/i;
    function num(x){ if(typeof x==='number') return x; if(typeof x==='string'){ var s=x.replace(/[^\d.,]/g,''); if(!s) return null;
      if(s.indexOf(',')>=0){ s=s.replace(/\./g,'').replace(',','.'); } else if(/\.\d{3}$/.test(s)){ s=s.replace(/\./g,''); } var v=parseFloat(s); return isNaN(v)?null:v; } return null; }
    function boy(o){
      var c=[o.value,o.beautifiedValue,o.size,o.sizeName,o.beden,o.numara,o.attributeValue];
      for(var i=0;i<c.length;i++){ if(typeof c[i]==='string'&&SAYI.test(c[i].trim().replace('-5',',5'))) return c[i].trim().replace(/-5$/,',5'); }
      var p=o.properties||o.attributes||o.variantAttributes;
      if(Array.isArray(p)) for(var j=0;j<p.length;j++){ var a=p[j]||{}; var ad=String(a.name||a.displayName||a.key||a.attributeName||'');
        if(/numara|beden|size|ölçü/i.test(ad)){ var v=(a.valueObject&&a.valueObject.actualValue)||a.value||a.attributeValue||a.displayValue; if(typeof v==='string') return v.trim(); } }
      return null;
    }
    function fyt(o){
      var p=o.price; var c=[o.sellingPrice&&o.sellingPrice.value, o.discountedPrice&&o.discountedPrice.value, p&&p.sellingPrice&&p.sellingPrice.value,
        p&&p.discountedPrice&&p.discountedPrice.value, p&&p.value, typeof p==='number'?p:null, typeof p==='string'?num(p):null, num(o.formattedPrice), o.finalPrice, o.salePrice];
      for(var i=0;i<c.length;i++){ var v=num(c[i]); if(v&&v>1) return v; } return null;
    }
    function rnk(o){ var p=o.properties||o.attributes||o.variantAttributes; if(Array.isArray(p)) for(var j=0;j<p.length;j++){ var a=p[j]||{}; var ad=String(a.name||a.displayName||a.key||a.attributeName||'');
        if(/renk|color|colour/i.test(ad)){ var v=(a.valueObject&&a.valueObject.actualValue)||a.value||a.attributeValue||a.displayValue; if(typeof v==='string') return v; } }
      return typeof o.color==='string'?o.color:(typeof o.renk==='string'?o.renk:''); }
    function stok(o){ var v=[o.inStock,o.isInStock,o.available,o.isAvailable,o.hasStock]; for(var i=0;i<v.length;i++){ if(v[i]===false) return false; if(v[i]===true) return true; }
      if(typeof o.stock==='number') return o.stock>0; if(typeof o.quantity==='number') return o.quantity>0; return true; }
    var bulunan=null;
    function gez(x,d){ if(bulunan||!x||d>9||typeof x!=='object') return;
      if(Array.isArray(x)){
        if(x.length>=2&&x.length<=80&&typeof x[0]==='object'&&x[0]){
          var liste=[]; for(var i=0;i<x.length;i++){ var o=x[i]; if(!o||typeof o!=='object') {liste=null;break;} var b=boy(o), f=fyt(o); if(b&&f) liste.push({t:b,fiyat:f,yok:!stok(o),renk:rnk(o)}); }
          if(liste&&liste.length>=Math.max(2,x.length*0.6)){ bulunan=liste; return; }
        }
        for(var k=0;k<x.length&&k<400;k++) gez(x[k],d+1); return;
      }
      for(var key in x){ if(Object.prototype.hasOwnProperty.call(x,key)) gez(x[key],d+1); if(bulunan) return; }
    }
    q('script').forEach(function(s){
      if(bulunan) return; var t=s.textContent||''; if(t.length<50||t.length>3000000) return;
      if(!/numara|beden|"size|variant/i.test(t)) return;
      var js=null;
      var tt=t.trim();
      if(/json/i.test(s.type||'')||/^[\[{]/.test(tt)) js=tt;
      else { var m=t.match(/^\s*(?:window\s*(?:\[\s*["'][^"']+["']\s*\]|\.[\w$]+)|var\s+[\w$]+|[\w$.]+)\s*=\s*/); if(m){ var g=t.slice(m[0].length).replace(/;\s*$/,''); if(/^[\[{]/.test(g)) js=g; } }
      if(!js) return; try{ gez(JSON.parse(js),0); }catch(e){}
    });
    if(bulunan) bedenFiyat=bulunan;
  }catch(e){}
  // Ürün fotoğrafı (kartlarda küçük resim için): og:image / twitter:image
  var img='';
  ['meta[property="og:image"]','meta[name="og:image"]','meta[name="twitter:image"]','meta[property="og:image:secure_url"]'].forEach(function(s){
    if(img) return; var e=document.querySelector(s); if(e&&e.content) img=e.content;
  });
  if(img){ try{ img=new URL(img, location.href).href; }catch(e){} }
  // Amazon: numara listesinin ham hali (tanılama ve numara sayfasını bulmak için)
  var amz=null;
  if(/amazon\./.test(location.hostname)){
    try{ var hh=document.documentElement.innerHTML; amz={asin:(location.pathname.match(/\/dp\/([A-Z0-9]{10})/)||[])[1]||''};
      ['dimensionValuesDisplayData','dimensionToAsinMap','dimensionValuesData','variationValues','dimensions'].forEach(function(k){
        var i=hh.indexOf('"'+k+'"'); if(i>=0) amz[k]=hh.slice(i,i+2500); });
      var tw=q('#twister,#twister_feature_div,#inline-twister-expander-content-size_name,[id*="size_name"]'); amz.twister=tw.slice(0,3).map(function(e){return e.outerHTML.slice(0,3000);});
    }catch(e){}
  }
  // Amazon: fiyat YALNIZCA satın al kutusundan (sayfadaki öneri/geçmiş şeritleri başka ürünlerin fiyatlarıdır)
  var amzKutu=null;
  if(/amazon\./.test(location.hostname)){
    try{
      var tx=function(s){ var e=document.querySelector(s); return e?(e.textContent||'').replace(/\s+/g,' ').trim():''; };
      var fs=['#corePrice_feature_div .a-price .a-offscreen','#corePriceDisplay_desktop_feature_div .a-price .a-offscreen',
              '#apex_desktop .a-price .a-offscreen','#apex_offerDisplay_desktop .a-price .a-offscreen','#price_inside_buybox',
              '#newBuyBoxPrice','#tp_price_block_total_price_ww .a-offscreen','#corePrice_desktop .a-price .a-offscreen'];
      var f=''; for(var i=0;i<fs.length&&!f;i++) f=tx(fs[i]);
      amzKutu={fiyat:f, baslik:tx('#productTitle'), stok:tx('#availability'),
        satici:tx('#sellerProfileTriggerId')||tx('#merchantInfoFeature_feature_div .offer-display-feature-text')||tx('#merchant-info'),
        sepet:!!document.querySelector('#add-to-cart-button,#buy-now-button')};
    }catch(e){}
  }
  // Sayfanın fiyat öğeleri (ekranda çizilmemiş olsalar da): yalnızca yapısal verideki fiyatı DOĞRULAMAK için.
  // Telefonda pencereye bağlı olmayan WebView, bazı sitelerin fiyat bloğunu metne katmıyor (Vatan, idefix).
  var domFiyat=[];
  try{
    var KOT=/old|eski|strike|line-through|was-?price|prev|onceki|önceki|list-?price|liste|install|taksit|kargo|cargo|shipping|puan|point/i;
    var TL=/^\s*(TL|₺)/, BICIM=/^\D{0,8}\d{1,3}(?:\.\d{3})*(?:,\d{1,2})?\s*(TL|₺)?$/;
    var adaylar=q('[itemprop="price"]').concat(q('body *'));
    for(var i=0;i<adaylar.length&&domFiyat.length<120;i++){
      var e=adaylar[i];
      if(e.children.length>3) continue;
      var t=(e.textContent||'').replace(/\s+/g,' ').trim();
      if(e.getAttribute('itemprop')==='price' && e.getAttribute('content')){ var n=Number(e.getAttribute('content')); if(n>0) t=n.toFixed(2).replace('.',',')+' TL'; }
      if(t.length>34 || !BICIM.test(t)) continue;
      if(!/(TL|₺)/.test(t)){
        var sib=e.nextElementSibling, pt=e.parentElement?(e.parentElement.textContent||'').replace(/\s+/g,' ').trim():'';
        if(sib && TL.test(sib.textContent||'')) t+=' TL'; else if(pt.length<34 && /(TL|₺)/.test(pt) && BICIM.test(pt)) t=pt; else continue;
      }
      if(e.closest('del,s,strike,script,style,noscript,option')) continue;
      var c='', cizik=false;
      for(var x=e,k=0;x&&k<3;x=x.parentElement,k++){
        c+=' '+(typeof x.className==='string'?x.className:'')+' '+(x.id||'');
        try{ if(/line-through/.test(getComputedStyle(x).textDecorationLine||'')) cizik=true; }catch(_){}
      }
      if(cizik || KOT.test(c)) continue;
      if(domFiyat.indexOf(t)<0) domFiyat.push(t);
    }
  }catch(e){}
  // Sepet kutuları (telefonda çizilmemiş olabilir): yalnızca fiyat + düğme içeren küçük öğeler; ürün adı taşıyan öneri kartları değil
  var sepetBlok=[];
  try{
    var SEPETRX=/sepete ekle|sepete at|hemen al/i, FRX=/\d{1,3}(?:\.\d{3})*(?:,\d{1,2})?\s*(?:TL|₺)/;
    var bosluklu=function(el){ var w=document.createTreeWalker(el,NodeFilter.SHOW_TEXT,null), p=[], n; while((n=w.nextNode())) { var v=n.nodeValue.trim(); if(v) p.push(v); } return p.join(' ').replace(/\s+/g,' '); };
    var adaylar2=q('body *').filter(function(e){ var t=e.textContent||''; return t.length<=260 && SEPETRX.test(t) && FRX.test(t) && !e.closest('script,style,noscript'); });
    adaylar2.filter(function(e){ return !adaylar2.some(function(o){ return o!==e && e.contains(o); }); }).forEach(function(e){
      if(sepetBlok.length>=10) return;
      var t=bosluklu(e), kalan=t.replace(/\d{1,3}(?:\.\d{3})*(?:,\d{1,2})?\s*(?:TL|₺)/g,' ').replace(/sepette|sepete|ekle|indirim|indirimli|fiyat[ıi]?|hemen|al|at|kdv|dahil|%\s*\d+|\d+/gi,' ').replace(/[^a-zçğıöşü]/gi,'');
      if(kalan.length<=12 && sepetBlok.indexOf(t)<0) sepetBlok.push(t);
    });
  }catch(e){}
  return JSON.stringify({domFiyat:domFiyat, sepetBlok:sepetBlok, amzKutu:amzKutu, aod:window.__aod||null, amz:amz, title:document.title, ld:ld, mn:mn, mp:mp, text:t.slice(0,30000), url:location.href, links:links, git:git, img:img, beden:beden, bedenFiyat:bedenFiyat});
})
