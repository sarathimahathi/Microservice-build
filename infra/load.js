import http from 'k6/http'
import {check,sleep} from 'k6'
export const options={vus:4,duration:'20s',thresholds:{checks:['rate==1'],http_req_duration:['p(95)<2000']}}
export default function(){
 http.setResponseCallback(http.expectedStatuses(401))
 check(http.get('http://gateway:9080/api/groups'),{'unauthenticated requests denied':r=>r.status===401})
 sleep(1)
}
