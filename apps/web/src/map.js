export async function deliveryMap({node,button,t,bangla,dialog,panel},initial,shop) {
  const L = await import("../vendor/leaflet/leaflet.js");
  const canvas = node("div","delivery-map");
  const tr = (en,bn) => bangla() ? bn : en;
  const status = node("small","",tr("Tap the map to set your delivery pin.","ম্যাপে চাপ দিয়ে ডেলিভারির পিন দিন।"));
  const center = shop.lat != null && shop.lng != null ? [shop.lat,shop.lng] : [23.233,90.67];
  let map,marker,point;
  const pin = (lat,lng) => {
    if (!canvas.isConnected) return;
    point = {lat:+Number(lat).toFixed(6),lng:+Number(lng).toFixed(6)};
    if (!marker) marker = L.circleMarker(point,{radius:10,color:"#fff",weight:3,fillColor:"#840029",fillOpacity:1}).addTo(map);
    marker.setLatLng(point);
    map.setView(point,Math.max(map.getZoom(),16),{animate:false});
    status.textContent = `${point.lat}, ${point.lng}`;
  };
  const gps = button(t("locate"),() => {
    function fail() { status.textContent = t("geoError");gps.disabled = false; }
    if (!navigator.geolocation) return fail();
    gps.disabled = true;
    navigator.geolocation.getCurrentPosition(({coords}) => {
      gps.disabled = false;
      pin(coords.latitude,coords.longitude);
    },fail,{timeout:10000,enableHighAccuracy:true});
  });
  const mount = () => {
    map = L.map(canvas,{scrollWheelZoom:false,zoomAnimation:false,fadeAnimation:false}).setView(center,14);
    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png",{
      maxZoom:19,attribution:'&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a>',
    }).addTo(map);
    map.on("click",event => pin(event.latlng.lat,event.latlng.lng));
    if (initial?.lat != null && initial?.lng != null) pin(initial.lat,initial.lng);
    const observer = new MutationObserver(() => {if (!canvas.isConnected) destroy();});
    function destroy() {
      observer.disconnect();
      dialog.removeEventListener("close",destroy);
      map.remove();
    }
    observer.observe(panel,{childList:true});
    dialog.addEventListener("close",destroy);
  };
  const chooseCenter = button(tr("Pin map centre","মাঝখানে পিন দিন"),() => {
    const {lat,lng} = map.getCenter();
    pin(lat,lng);
  },"back");
  return {el:node("div","map-picker",gps,canvas,status,chooseCenter),mount,pin,read:() => point};
}
