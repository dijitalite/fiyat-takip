// Amazon sayfası okunmadan önce: satın al kutusunda fiyat yoksa ürünün tüm satıcı tekliflerini yükler.
// Döner: 'aod' (teklifler yükleniyor, birkaç saniye beklenmeli) ya da 'tamam'.
(function(){try{
  if(!/amazon\./.test(location.hostname)) return 'tamam';
  if(window.__aod) return 'tamam';
  var bu=(location.pathname.match(/\/(?:dp|gp\/product|gp\/aw\/d|gp\/offer-listing)\/([A-Z0-9]{10})/)||[])[1]||'';
  if(!bu) return 'tamam';
  var fs=['#corePrice_feature_div .a-price .a-offscreen','#corePriceDisplay_desktop_feature_div .a-price .a-offscreen',
          '#apex_desktop .a-price .a-offscreen','#apex_offerDisplay_desktop .a-price .a-offscreen','#price_inside_buybox','#newBuyBoxPrice'];
  // Satın al kutusu olsa da olmasa da tüm satıcı teklifleri yüklenir (öne çıkan teklif de listede); en düşük yeni ürün teklifi alınır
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
      var l=ayikla(x); if(l.length||/aod-container|aod-no-offer/i.test(x)) window.__aod={teklifler:l, adres:i, boy:x.length}; else dene(i+1);
    }).catch(function(e){ dene(i+1); });
  }
  dene(0);
  return 'aod';
}catch(x){return 'tamam';}})