// Numaralı ürünlerde (ayakkabı, giyim) telefon sayfayı okumadan önce bu betiği çalıştırır.
// N: istenen numara ("46"), R: ürünün rengi (diğer mağazaların başlıklarından; "siyah" gibi, boş olabilir).
// Döner: 'sayfa' (bu sayfa zaten numaranın sayfası), 'gidildi' (numaranın kendi sayfasına gidiliyor),
// 'aod' (Amazon: tüm satıcı teklifleri yükleniyor), 'tiklandi' (numara seçildi), 'tukendi', 'yok'.
(function(N,R){try{
  function sade(x){ return String(x||'').replace(/\s+/g,'').replace(',','.').toUpperCase().replace(/^(EU|TR)/,'').replace(/(EU|TR|NUMARA|NO|BEDEN)$/,''); }
  var hedef=sade(N);
  function esit(t){ return sade(t)===hedef; }
  var BEDEN=/^(\d{2}(?:[.,]5)?|\d{2}\s?[\/-]\s?\d{2}|XXS|XS|S|M|L|XL|XXL|XXXL|2XL|3XL|4XL)(\s?EU)?$/i;
  var RENK={siyah:['black','siyah'],beyaz:['white','beyaz'],lacivert:['navy','lacivert'],gri:['gray','grey','gri'],
    'kırmızı':['red','kırmızı'],'yeşil':['green','yeşil'],mavi:['blue','mavi'],bej:['beige','bej'],kahverengi:['brown','kahve'],
    pembe:['pink','pembe'],mor:['purple','mor'],turuncu:['orange','turuncu'],'sarı':['yellow','sarı']};
  function yazi(e){ return (e.innerText||e.textContent||'').replace(/\s+/g,' ').trim(); }

  // ---------------- Amazon: her numara ayrı ürün sayfası
  if(/amazon\./.test(location.hostname)){
    var bu=(location.pathname.match(/\/(?:dp|gp\/product|gp\/aw\/d)\/([A-Z0-9]{10})/)||[])[1]||'';
    var h=document.documentElement.innerHTML;
    var m=h.match(/"dimensionValuesDisplayData"\s*:\s*(\{[^}]*\})/);
    var d=null; try{ d=m?JSON.parse(m[1]):null; }catch(x){}
    if(!d) return 'yok';
    var adaylar=[];
    for(var a in d){ var v=Array.isArray(d[a])?d[a]:[d[a]]; var boy=false, renk='';
      for(var z=0;z<v.length;z++){ if(esit(v[z])) boy=true; else if(!BEDEN.test(String(v[z]).trim())) renk=String(v[z]); }
      if(boy) adaylar.push({asin:a, renk:renk}); }
    if(!adaylar.length) return 'yok';
    var buRenk=''; if(d[bu]){ var cv=Array.isArray(d[bu])?d[bu]:[d[bu]]; for(var y=0;y<cv.length;y++){ if(!BEDEN.test(String(cv[y]).trim())&&!esit(cv[y])) buRenk=String(cv[y]); } }
    var sec=null;
    if(R){ var es=RENK[R]||[R]; for(var i=0;i<adaylar.length&&!sec;i++){ var ilk=adaylar[i].renk.toLowerCase().split(/[-\/,]/)[0];
      for(var k=0;k<es.length;k++){ if(ilk.indexOf(es[k])>=0){ sec=adaylar[i]; break; } } } }
    if(!sec&&buRenk){ for(var j=0;j<adaylar.length;j++){ if(adaylar[j].renk===buRenk){ sec=adaylar[j]; break; } } }
    if(!sec) sec=adaylar[0];
    if(sec.asin!==bu){ location.href=location.origin+'/dp/'+sec.asin+'?th=1&psc=1'; return 'gidildi'; }
    // Doğru sayfadayız. Öne çıkan teklif (satın al kutusu) yoksa tüm satıcıların tekliflerini yükle.
    var fiyatVar=document.querySelector('#corePrice_feature_div .a-offscreen, #corePriceDisplay_desktop_feature_div .a-offscreen, #apex_desktop .a-price .a-offscreen');
    var t=document.body?document.body.innerText:'';
    if(!fiyatVar||/Satın Alma Seçeneklerini Gör|Öne çıkan teklifleri olmayan/i.test(t)){
      window.__aod={bekliyor:true};
      var adresler=[location.origin+'/gp/product/ajax/?asin='+bu+'&m=&smid=&sourcecustomerorglistid=&sourcecustomerorglistitemid=&sr=&pc=dp&experienceId=aodAjaxMain',
                    location.origin+'/gp/product/ajax/aodAjaxMain/?asin='+bu+'&pc=dp&experienceId=aodAjaxMain'];
      function fiyatOf(o){
        var w=o.querySelector('.a-price-whole'), fr=o.querySelector('.a-price-fraction');
        if(w){ var a=(w.textContent||'').replace(/[^\d.]/g,''); var b=fr?(fr.textContent||'').replace(/\D/g,''):''; if(a) return a+','+(b||'00'); }
        var p=o.querySelector('.a-price .a-offscreen'); var t=p?(p.textContent||'').trim():''; if(/\d/.test(t)) return t;
        var mm=(o.textContent||'').replace(/\s+/g,'').match(/(\d{1,3}(?:\.\d{3})*,\d{2})(?:TL|₺)/); return mm?mm[1]:''; }
      function ayikla(x){
        var doc=new DOMParser().parseFromString(x,'text/html'); var list=[];
        var tek=doc.querySelectorAll('#aod-pinned-offer, #aod-offer');
        for(var q=0;q<tek.length;q++){ var o=tek[q];
          var pt=fiyatOf(o);
          var hd=((o.querySelector('#aod-offer-heading')||{}).textContent||'').replace(/\s+/g,' ').trim();
          var sat=((o.querySelector('#aod-offer-soldBy a')||o.querySelector('#aod-offer-soldBy .a-color-base')||{}).textContent||'').replace(/\s+/g,' ').trim();
          if(pt) list.push({fiyat:pt.replace(/\s+/g,' ').trim(), durum:hd, satici:sat}); }
        return list;
      }
      function dene(i){
        if(i>=adresler.length){ window.__aod={teklifler:[], denendi:adresler.length}; return; }
        fetch(adresler[i],{credentials:'include'}).then(function(r){return r.text();}).then(function(x){
          var l=ayikla(x); if(l.length) window.__aod={teklifler:l, adres:i, boy:x.length}; else dene(i+1);
        }).catch(function(e){ dene(i+1); });
      }
      dene(0);
      return 'aod';
    }
    return 'sayfa';
  }

  // ---------------- Açılır liste
  var sel=document.querySelectorAll('select');
  for(var s=0;s<sel.length;s++){ var op=sel[s].options; for(var u=0;u<op.length;u++){ if(esit(op[u].text)){
    if(op[u].disabled) return 'tukendi';
    sel[s].value=op[u].value; sel[s].dispatchEvent(new Event('input',{bubbles:true})); sel[s].dispatchEvent(new Event('change',{bubbles:true}));
    return 'tiklandi'; } } }

  // ---------------- Numara düğmeleri: numara/beden kutusunun içindeki ya da en az 3 numara kardeşi olan öğeler
  var KAP='[class*="size"],[class*="Size"],[class*="beden"],[class*="Beden"],[class*="numara"],[class*="Numara"],[class*="variant"],[class*="Variant"],[data-size],[id*="size"],[id*="Size"],[id*="beden"]';
  function kardes(c){ if(!c) return 0; var n=0; for(var i=0;i<c.children.length&&i<80;i++){ if(BEDEN.test(yazi(c.children[i]))) n++; } return n; }
  function secenekMi(e){ if(e.closest(KAP)) return true; var p=e.parentElement; return kardes(p)>=3||kardes(p&&p.parentElement)>=3||kardes(p&&p.parentElement&&p.parentElement.parentElement)>=3; }
  var el=document.querySelectorAll('a,button,li,label,span,div,[role="radio"],[role="option"]');
  for(var w=0;w<el.length;w++){ var e=el[w];
    if(e.children.length>2) continue;
    var tx=yazi(e); if(!tx||tx.length>8||!esit(tx)||!secenekMi(e)) continue;
    var c=String((e.className&&e.className.baseVal!==undefined)?e.className.baseVal:(e.className||''))+' '+String((e.parentElement&&e.parentElement.className)||'');
    if(e.disabled||e.getAttribute('aria-disabled')==='true'||e.hasAttribute('disabled')||/disabled|passive|soldout|sold-out|out-of-stock|outofstock|unavailable|no-stock|nostock|t[uü]kendi|notavailable|inactive/i.test(c)) return 'tukendi';
    var link=e.closest('a[href]');
    if(link){ var hr=link.getAttribute('href')||'';
      if(hr&&!/^(#|javascript)/i.test(hr)&&link.href.split('#')[0]!==location.href.split('#')[0]){ location.href=link.href; return 'gidildi'; } }
    var hedefEl=e.closest('button,a,label,[role="radio"],[role="option"]')||e;
    hedefEl.scrollIntoView({block:'center'}); hedefEl.click(); return 'tiklandi';
  }
  return 'yok';
}catch(x){return 'yok';}})
