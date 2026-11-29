export async function api(path, options={}) {
  const token=localStorage.getItem('tablelane_token');
  const response=await fetch(`/api${path}`,{...options,headers:{...(options.body instanceof FormData ? {} : {'Content-Type':'application/json'}),...(token?{Authorization:`Bearer ${token}`}:{})}});
  const data=await response.json();
  if(!response.ok) throw Error(data.detail || 'Please check the form');
  return data;
}
export const send=(method,data)=>({method,body:JSON.stringify(data)});
