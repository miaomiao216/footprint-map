#!/usr/bin/env python3
"""足迹地图账号/同步服务（纯标准库，单文件，可迁移）。
部署：任意机器 python3 server.py，数据与配置都在本目录：
  config.json  SMTP 发信配置（见 config.example.json）
  data.db      SQLite（账号/token/同步数据）
环境变量：PORT（默认 18081）、HOST（默认 127.0.0.1）
换服务器：整个目录打包拷走，改 App 里 API 地址（或 DNS/Funnel 指向）即可。
"""
import hashlib, hmac, json, math, os, re, secrets, smtplib, sqlite3, ssl, time
from email.header import Header
from email.mime.text import MIMEText
from email.utils import formataddr
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

BASE = os.path.dirname(os.path.abspath(__file__))
DB = os.path.join(BASE, "data.db")
CFG_PATH = os.path.join(BASE, "config.json")
PORT = int(os.environ.get("PORT", "18081"))
HOST = os.environ.get("HOST", "127.0.0.1")
EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
CODE_TTL = 600          # 验证码 10 分钟
TOKEN_TTL = 90 * 86400  # token 90 天
MAX_BODY = 32 * 1024 * 1024

def cfg():
    try:
        with open(CFG_PATH, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return {}

def db():
    c = sqlite3.connect(DB, timeout=10)
    c.execute("PRAGMA journal_mode=WAL")
    c.executescript("""
    CREATE TABLE IF NOT EXISTS users(email TEXT PRIMARY KEY, created INTEGER);
    CREATE TABLE IF NOT EXISTS codes(email TEXT PRIMARY KEY, hash TEXT, exp INTEGER,
                                     attempts INTEGER, last_sent INTEGER, sent_count INTEGER, window_start INTEGER);
    CREATE TABLE IF NOT EXISTS tokens(hash TEXT PRIMARY KEY, email TEXT, exp INTEGER);
    CREATE TABLE IF NOT EXISTS sync(email TEXT PRIMARY KEY, version INTEGER, data TEXT, updated INTEGER);
    CREATE TABLE IF NOT EXISTS ip_hits(ip TEXT, ts INTEGER);
    CREATE TABLE IF NOT EXISTS friend_req(from_email TEXT, to_email TEXT, ts INTEGER,
                                          PRIMARY KEY(from_email, to_email));
    CREATE TABLE IF NOT EXISTS friends(a TEXT, b TEXT, ts INTEGER, PRIMARY KEY(a, b));
    CREATE TABLE IF NOT EXISTS settings(email TEXT PRIMARY KEY, share INTEGER);
    """)
    return c

def sha(s):
    return hashlib.sha256(s.encode()).hexdigest()

def send_code_email(email, code):
    c = cfg().get("smtp") or {}
    if not (c.get("host") and c.get("user") and c.get("password")):
        return False, "mail_not_configured"
    msg = MIMEText(
        f"你的足迹地图登录验证码是：{code}\n\n10 分钟内有效，请勿转发给任何人。\n不是你本人操作请忽略这封邮件。",
        "plain", "utf-8")
    msg["Subject"] = Header(f"【足迹地图】登录验证码 {code}", "utf-8")
    msg["From"] = formataddr((str(Header("足迹地图", "utf-8")), c.get("from") or c["user"]))
    msg["To"] = email
    try:
        port = int(c.get("port", 465))
        if port == 465:
            srv = smtplib.SMTP_SSL(c["host"], port, timeout=15,
                                   context=ssl.create_default_context())
        else:
            srv = smtplib.SMTP(c["host"], port, timeout=15)
            srv.starttls(context=ssl.create_default_context())
        srv.login(c["user"], c["password"])
        srv.sendmail(c.get("from") or c["user"], [email], msg.as_string())
        srv.quit()
        return True, ""
    except Exception as e:
        return False, "mail_send_failed:" + type(e).__name__

# 城市坐标（与 App labels-data.js 同源：Natural Earth/Wikidata，类别=市），排行榜算城市数用
CITIES = [["东京",35.69,139.75],["纽约",40.75,-73.98],["墨西哥城",19.44,-99.13],["孟买",19.02,72.86],["圣保罗",-23.56,-46.63],["德里",28.67,77.23],["加尔各答",22.5,88.32],["卡拉奇",24.87,66.99],["达卡",23.73,90.41],["大阪",34.75,135.46],["布宜诺斯艾利斯",-34.6,-58.4],["洛杉矶",33.99,-118.18],["开罗",30.05,31.25],["里约热内卢",-22.92,-43.23],["芝加哥",41.83,-87.75],["首尔",37.57,127.0],["马尼拉",14.61,120.98],["伊斯坦布尔",41.11,29.01],["莫斯科",55.75,37.61],["拉各斯",6.45,3.39],["雅加达",-6.17,106.83],["巴黎",48.87,2.33],["金奈",13.09,80.28],["利马",-12.05,-77.05],["金沙萨",-4.33,15.31],["德黑兰",35.67,51.42],["伦敦",51.5,-0.12],["波哥大",4.6,-74.09],["香港",22.31,114.18],["Amaravati",16.53,80.52],["拉合尔",31.56,74.35],["海得拉巴",17.4,78.48],["曼谷",13.75,100.51],["Bengaluru",12.97,77.56],["台北",25.04,121.57],["圣地亚哥",-33.45,-70.67],["Belo Horizonte",-19.91,-43.92],["Philadelphia",40.0,-75.17],["胡志明市",10.78,106.69],["喀土穆",15.59,32.53],["Ahmedabad",23.03,72.58],["罗安达",-8.84,13.23],["迈阿密",25.79,-80.23],["马德里",40.4,-3.69],["巴格达",33.34,44.39],["多伦多",43.7,-79.42],["新加坡",1.29,103.85],["河内",21.04,105.85],["安卡拉",39.93,32.86],["阿比让",5.32,-4.04],["Brasília",-15.78,-47.92],["Washington,  D.C.",38.9,-77.01],["利雅得",24.64,46.77],["平壤",39.02,125.75],["达累斯萨拉姆",-6.8,39.27],["阿尔及尔",36.77,3.05],["加拉加斯",10.5,-66.92],["柏林",52.52,13.4],["雅典",37.99,23.73],["亚的斯亚贝巴",9.04,38.7],["喀布尔",34.52,69.18],["开普敦",-33.92,18.43],["罗马",41.9,12.48],["内罗毕",-1.28,36.81],["突尼斯",36.8,10.18],["大马士革",33.5,36.3],["里斯本",38.72,-9.15],["基辅",50.44,30.51],["达喀尔",14.72,-17.48],["维也纳",48.2,16.36],["Port-au-Prince",18.54,-72.34],["Asunción",-25.29,-57.64],["贝鲁特",33.87,35.51],["巴库",40.4,49.86],["明斯克",53.9,27.56],["Sanaa",15.36,44.2],["布加勒斯特",44.44,26.1],["哈瓦那",23.13,-82.37],["科威特城",29.37,47.98],["Santo Domingo",18.47,-69.9],["阿克拉",5.55,-0.22],["的黎波里",32.89,13.18],["塔什干",41.31,69.29],["多哈",25.29,51.53],["蒙得维的亚",-34.86,-56.17],["Lomé",6.13,1.22],["Harare",-17.82,31.04],["Kampala",0.32,32.58],["Rabat",34.03,-6.84],["Maputo",-25.95,32.59],["Abuja",9.09,7.53],["Antananarivo",-18.91,47.51],["基多",-0.21,-78.5],["San Salvador",13.71,-89.2],["Bamako",12.65,-8.0],["Conakry",9.53,-13.68],["Yaoundé",3.87,11.51],["金边",11.55,104.91],["拉巴斯",-16.5,-68.15],["布达佩斯",47.5,19.08],["华沙",52.25,21.0],["吉隆坡",3.17,101.7],["布鲁塞尔",50.84,4.33],["Lusaka",-15.41,28.28],["Pretoria",-25.7,28.23],["巴拿马城",8.97,-79.53],["San José",9.94,-84.09],["Brazzaville",-4.26,15.28],["渥太华",45.42,-75.7],["索非亚",42.69,23.31],["Ouagadougou",12.37,-1.53],["布拉格",50.09,14.46],["斯德哥尔摩",59.35,18.1],["杜尚别",38.56,68.77],["Mogadishu",2.07,45.36],["安曼",31.95,35.93],["Guatemala City",14.62,-90.53],["第比利斯",41.73,44.79],["贝尔格莱德",44.82,20.47],["埃里温",40.18,44.51],["耶路撒冷",31.78,35.21],["都柏林",53.34,-6.25],["Monrovia",6.31,-10.8],["赫尔辛基",60.18,24.93],["København",55.68,12.56],["阿姆斯特丹",52.35,4.91],["Haora",22.58,88.33],["达拉斯",32.82,-96.84],["波士顿",42.33,-71.07],["巴塞罗那",41.39,2.18],["St.  Petersburg",59.94,30.31],["Pune",18.53,73.85],["Chattogram",22.33,91.8],["亚特兰大",33.83,-84.4],["悉尼",-33.92,151.18],["横滨",35.43,139.6],["新北",25.01,121.47],["菲尼克斯",33.54,-112.07],["Detroit",42.33,-83.08],["Guadalajara",20.67,-103.33],["Alexandria",31.2,29.95],["Surat",21.2,72.84],["Porto Alegre",-30.05,-51.2],["Fortaleza",-3.75,-38.58],["Montréal",45.5,-73.59],["Recife",-8.07,-34.92],["仰光",16.79,96.16],["休斯敦",29.82,-95.34],["Monterrey",25.67,-100.33],["墨尔本",-37.82,144.97],["Irvine",33.68,-117.83],["Benoni",-26.15,28.33],["Stuttgart",48.78,9.2],["釜山",35.1,129.01],["名古屋",35.16,136.91],["西雅图",47.57,-122.34],["San Diego",32.82,-117.18],["吉达",21.52,39.22],["Kano",12.0,8.52],["米兰",45.47,9.2],["Surabaya",-7.25,112.75],["Medellín",6.28,-75.58],["法兰克福",50.1,8.68],["特拉维夫",32.08,34.77],["Jaipur",26.92,75.81],["Kanpur",26.46,80.32],["Curitiba",-25.42,-49.32],["Salvador",-12.97,-38.48],["旧金山",37.77,-122.42],["约翰内斯堡",-26.17,28.03],["卡萨布兰卡",33.6,-7.62],["Quezon City",14.65,121.03],["Katowice",50.26,19.02],["Bekasi",-6.22,106.97],["Mannheim",49.5,8.47],["Faisalabad",31.41,73.11],["大邱",35.87,128.61],["Giza",30.01,31.19],["仁川",37.48,126.64],["Baltimore",39.3,-76.62],["Birmingham",52.48,-1.92],["İzmir",38.44,27.15],["Omdurman",15.62,32.48],["Ibadan",7.38,3.93],["George Town",5.41,100.33],["福冈",33.6,130.41],["仙台",38.29,141.02],["Lucknow",26.86,80.91],["Campinas",-22.9,-47.1],["台中",24.15,120.68],["San Juan",18.44,-66.13],["高雄",22.63,120.27],["Minneapolis",44.98,-93.25],["Tampa",27.95,-82.46],["Aleppo",36.23,37.17],["Durban",-29.86,30.98],["Naples",40.84,14.24],["Bandung",-6.95,107.57],["Guayaquil",-2.22,-79.92],["Cali",3.4,-76.5],["札幌",43.08,141.34],["Nagpur",21.17,79.09],["Mashhad",36.27,59.57],["丹佛",39.74,-104.99],["温哥华",49.28,-123.12],["Fort Lauderdale",26.14,-80.14],["Dammam",26.43,50.1],["Long Beach",33.79,-118.16],["Rawalpindi",33.6,73.04],["Saidu",34.75,72.35],["台南",23.0,120.2],["Manchester",53.5,-2.25],["Haiphong",20.83,106.68],["Douala",4.06,9.71],["Barranquilla",10.96,-74.8],["京都",35.03,135.75],["Indore",22.72,75.86],["拉斯维加斯",36.21,-115.22],["Portland",45.52,-122.68],["Cleveland",41.47,-81.7],["Pittsburgh",40.43,-80.0],["Santa Cruz",-17.75,-63.23],["布里斯班",-27.45,153.03],["St. Louis",38.64,-90.24],["Maracaibo",10.73,-71.66],["Puebla",19.05,-98.2],["Medan",3.58,98.65],["Hiroshima",34.39,132.44],["Patna",25.63,85.13],["Belém",-1.45,-48.48],["Goiânia",-16.72,-49.3],["Essen",51.45,7.02],["Kawasaki",35.53,139.71],["Kalyan",19.25,73.16],["Niterói",-22.9,-43.1],["中坜",24.97,121.22],["Toluca",19.33,-99.67],["Karaj",35.8,50.97],["Virginia Beach",36.86,-75.98],["Leeds",53.83,-1.58],["Turin",45.07,7.67],["Kōbe",34.68,135.17],["Oakland",37.77,-122.22],["Vitória",-20.32,-40.37],["Kumasi",6.69,-1.63],["Santos",-23.95,-46.33],["San Bernardino",34.12,-117.3],["Gujranwala",32.16,74.18],["Nasik",20.0,73.78],["Agra",27.17,78.01],["Vadodara",22.31,73.18],["Kansas City",39.11,-94.61],["Ft.  Worth",32.74,-97.34],["Indianapolis",39.75,-86.17],["Kharkiv",50.0,36.25],["Bursa",40.2,29.07],["Daejeon",36.34,127.42],["Gwangju",35.17,126.91],["León",21.15,-101.7],["Kaduna",10.52,7.44],["Florence",43.78,11.25],["圣地亚哥",19.5,-70.67],["Kochi",10.02,76.22],["Tabriz",38.09,46.3],["Ludhiana",30.93,75.87],["Khulna",22.84,89.56],["San Jose",37.3,-121.85],["Sacramento",38.58,-121.47],["San Antonio",29.49,-98.51],["Valencia",10.23,-67.98],["Cincinnati",39.16,-84.46],["Multan",30.2,71.45],["海得拉巴",25.38,68.37],["Tijuana",32.5,-117.08],["Palembang",-2.98,104.75],["Lyon",45.77,4.83],["Vishakhapatnam",17.73,83.3],["Isfahan",32.7,51.7],["Bhopal",23.25,77.41],["Coimbatore",11.0,76.95],["Manaus",-3.1,-60.0],["Córdoba",-31.4,-64.18],["汉堡",53.55,10.0],["珀斯",-31.95,115.84],["Sheffield",53.37,-1.5],["Abbottabad",34.15,73.2],["Duisburg",51.43,6.75],["Cilacap",-7.72,109.02],["Düsseldorf",51.22,6.78],["Providence",41.82,-71.42],["Birmingham",33.53,-86.82],["Porto",41.15,-8.62],["Ciudad Juárez",31.69,-106.49],["南浦",38.77,125.45],["Warangal",18.01,79.58],["West Palm Beach",26.75,-80.12],["Columbus",39.98,-82.99],["Vila Velha",3.22,-51.22],["Benin City",6.34,5.62],["Allahabad",25.46,81.84],["Ghaziabad",28.66,77.41],["Meerut",29.0,77.7],["Dhanbad",23.8,86.42],["Rajkot",22.31,70.8],["Austin",30.27,-97.74],["Orlando",28.51,-81.38],["Adana",37.0,35.32],["The Hague",52.08,4.27],["Omsk",54.99,73.4],["Torreón",25.57,-103.42],["Mbuji-Mayi",-6.15,23.6],["Faridabad",28.44,77.31],["Srinagar",34.1,74.81],["Vijayawada",16.52,80.63],["Marseille",43.29,5.37],["Mosul",36.35,43.14],["Jabalpur",23.18,79.95],["Maceió",-9.62,-35.73],["Vila Velha",-20.37,-40.32],["Rosario",-32.95,-60.67],["Mandalay",21.97,96.08],["Jamshedpur",22.79,86.2],["Raleigh",35.82,-78.64],["Milwaukee",43.05,-87.92],["Glasgow",55.88,-4.25],["Seville",37.41,-5.98],["Peshawar",34.01,71.53],["Nizhny Novgorod",56.33,44.0],["叶卡捷琳堡",56.85,60.6],["Samara",53.2,50.15],["新西伯利亚",55.03,82.96],["Davao",7.11,125.63],["Semarang",-6.96,110.42],["Makassar",-5.14,119.43],["Lubumbashi",-11.68,27.48],["Banghazi",32.12,20.06],["阿拉木图",43.33,76.91],["Shiraz",29.63,52.57],["Amritsar",31.64,74.87],["Varanasi",25.33,83.0],["Asansol",23.69,86.98],["Madurai",9.92,78.12],["阿德莱德",-34.93,138.6],["Makkah",21.43,39.82],["慕尼黑",48.13,11.57],["迪拜",25.23,55.28],["日内瓦",46.21,6.14],["奥克兰",-36.85,174.76],["Mesa",33.42,-111.74],["Sharjah",25.37,55.41],["Changwon",35.22,128.58],["Nezahualcoyotl",19.41,-99.03],["Ikare",7.53,5.76],["Haifa",32.82,34.98],["Barquisimeto",10.05,-69.3],["Suwon",37.26,127.01],["Rotterdam",51.92,4.48],["Vereeniging",-26.65,27.96],["Ulsan",35.55,129.32],["Bucaramanga",7.13,-73.13],["Lille",50.65,3.08],["Maracay",10.25,-67.6],["Can Tho",10.05,105.77],["Cochabamba",-17.41,-66.17],["Gaziantep",37.08,37.38],["Homs",34.73,36.72],["Cagayan de Oro",8.45,124.69],["Cologne",50.93,6.95],["Bridgeport",41.18,-73.2],["Sholapur",17.67,75.9],["Aurangabad",19.9,75.32],["Dnipro",48.48,35.0],["Da Nang",16.06,108.25],["Medina",24.5,39.58],["Rostov",47.24,39.71],["Chelyabinsk",55.16,61.44],["Port Harcourt",4.81,7.01],["Djibouti",11.6,43.15],["Ranchi",23.37,85.33],["São Luís",-2.51,-44.27],["Natal",-5.78,-35.24],["Memphis",35.12,-90.0],["Norfolk",36.85,-76.28],["Buffalo",42.88,-78.88],["Tegucigalpa",14.1,-87.22],["Aden",12.78,45.01],["Niamey",13.52,2.11],["Managua",12.15,-86.27],["加德满都",27.72,85.31],["Fez",34.06,-5.0],["Port Elizabeth",-33.97,25.6],["Ufa",54.79,56.04],["Kazan",55.75,49.12],["Kingston",17.98,-76.77],["N'Djamena",12.12,15.05],["Bhilai",21.22,81.43],["Florianópolis",-27.58,-48.52],["Calgary",51.08,-114.08],["Tirana",41.33,19.82],["Huambo",-12.75,15.76],["Naypyidaw",19.77,96.12],["Zürich",47.38,8.55],["Edmonton",53.55,-113.5],["Kigali",-1.95,30.06],["阿什哈巴德",37.95,58.38],["Freetown",8.47,-13.24],["伊斯兰堡",33.7,73.16],["马斯喀特",23.61,58.59],["乌兰巴托",47.92,106.91],["Riga",56.95,24.1],["比什凯克",42.88,74.58],["萨格勒布",45.8,16.0],["Nouakchott",18.09,-15.98],["万象",17.97,102.6],["Bangui",4.37,18.56],["Cotonou",6.4,2.52],["奥斯陆",59.92,10.75],["Port Louis",-20.17,57.5],["Manama",26.24,50.58],["阿布扎比",24.47,54.37],["Chișinău",47.01,28.86],["Asmara",15.33,38.93],["Lilongwe",-13.98,33.78],["Libreville",0.39,9.46],["Sarajevo",43.85,18.38],["Pristina",42.67,21.17],["Skopje",42.0,21.43],["Bloemfontein",-29.12,26.23],["Vilnius",54.68,25.32],["Hargeisa",9.56,44.07],["Bratislava",48.15,17.12],["Bissau",11.87,-15.6],["Maseru",-29.32,27.48],["Tallinn",59.43,24.73],["Valletta",35.9,14.51],["惠灵顿",-41.3,174.78],["Port-of-Spain",10.65,-61.52],["Ljubljana",46.06,14.51],["Bujumbura",-3.38,29.36],["Port Moresby",-9.46,147.19],["Nur-Sultan",51.18,71.43],["Bandar Seri Begawan",4.88,114.93],["Canberra",-35.28,149.13],["新德里",28.6,77.2],["Bern",46.92,7.47],["Dili",-8.56,125.58],["Georgetown",6.8,-58.17],["Paramaribo",5.84,-55.17],["Windhoek",-22.57,17.08],["Sucre",-19.04,-65.26],["Nassau",25.08,-77.35],["Nicosia",35.17,33.37],["Bridgetown",13.1,-59.62],["科伦坡",6.93,79.86],["Yamoussoukro",6.82,-5.28],["Gaborone",-24.65,25.91],["Podgorica",42.47,19.27],["Reykjavík",64.15,-21.95],["Malabo",3.75,8.78],["Suva",-18.13,178.44],["Moroni",-11.7,43.24],["Malé",4.17,73.5],["Praia",14.92,-23.52],["Luxembourg",49.61,6.13],["Mbabane",-26.32,31.13],["Thimphu",27.47,89.64],["Honiara",-9.44,159.95],["São Tomé",0.33,6.73],["Apia",-13.84,-171.74],["Andorra",42.5,1.52],["Kingstown",13.15,-61.21],["Hamilton",32.29,-64.78],["Vaduz",47.13,9.52],["Monaco",43.74,7.41],["Banjul",13.45,-16.59],["Castries",14.0,-61.0],["Saint John's",17.12,-61.85],["Port Vila",-17.73,168.32],["Nuku'alofa",-21.14,-175.22],["San Marino",43.94,12.44],["Tarawa",1.34,173.02],["Saint George's",12.05,-61.74],["Victoria",-4.62,55.45],["Majuro",7.1,171.38],["Roseau",15.3,-61.39],["Basseterre",17.3,-62.72],["Belmopan",17.25,-88.77],["Melekeok",7.49,134.63],["Palikir",6.92,158.15],["Funafuti",-8.52,179.22],["Vatican City",41.9,12.45],["杭州市",30.25,120.17],["西安市",34.26,108.94],["拉萨市",29.65,91.14],["沈阳市",41.8,123.43],["武汉市",30.59,114.3],["深圳市",22.55,114.05],["广州市",23.13,113.26],["南京市",32.06,118.78],["乌鲁木齐市",43.82,87.61],["揭阳市",23.55,116.36],["鸡西市",45.29,130.96],["遵义市",27.7,106.93],["锦州市",41.11,121.13],["佳木斯市",46.81,130.37],["自贡市",29.35,104.76],["成都市",30.66,104.06],["郑州市",34.75,113.66],["景德镇市",29.29,117.2],["佛山市",23.03,113.11],["阜新市",42.01,121.65],["茂名市",21.66,110.92],["柳州市",24.33,109.43],["苏州市",31.3,120.62],["温州市",28.0,120.66],["无锡市",31.57,120.28],["湖州市",30.89,120.09],["紹興市",30.0,120.58],["宁波市",29.88,121.55],["徐州市",34.26,117.19],["连云港市",34.59,119.18],["宿迁市",33.93,118.28],["盐城市",33.35,120.16],["扬州市",32.39,119.44],["泰州市",32.48,119.9],["南通市",31.98,120.89],["鎮江市",32.21,119.46],["常州市",31.81,119.97],["嘉兴市",30.75,120.75],["金华市",29.1,119.65],["衢州市",28.95,118.88],["台州市",28.66,121.42],["丽水市",28.45,119.92],["舟山市",29.99,122.2],["石家庄市",38.04,114.51],["唐山市",39.63,118.17],["秦皇岛市",39.94,119.59],["邯郸市",36.61,114.49],["邢台市",37.07,114.48],["保定市",38.87,115.48],["张家口市",40.81,114.88],["承德市",40.97,117.93],["沧州市",38.3,116.85],["廊坊市",39.52,116.7],["衡水市",37.73,115.69],["珠海市",22.27,113.57],["汕头市",23.35,116.68],["韶关市",24.8,113.59],["江门市",22.58,113.08],["湛江市",21.2,110.4],["肇庆市",23.05,112.47],["惠州市",23.11,114.42],["梅州市",24.3,116.12],["汕尾市",22.77,115.33],["河源市",23.75,114.69],["阳江市",21.86,111.96],["清远市",23.68,113.05],["东莞市",23.05,113.75],["中山市",22.53,113.35],["潮州市",23.67,116.63],["云浮市",22.92,112.04],["福州市",26.08,119.29],["南平市",26.64,118.17],["莆田市",25.44,119.01],["三明市",26.27,117.63],["泉州市",24.91,118.59],["厦门市",24.48,118.08],["漳州市",24.51,117.66],["龙岩市",25.09,117.02],["宁德市",26.66,119.52],["西宁市",36.62,101.78],["黃石市",30.2,115.03],["十堰市",32.64,110.78],["荆州市",30.32,112.24],["宜昌市",30.71,111.28],["襄阳市",32.07,112.15],["鄂州市",30.4,114.88],["荆门市",31.04,112.21],["孝感市",30.93,113.91],["黄冈市",30.45,114.88],["咸寧市",29.83,114.33],["随州市",31.72,113.37],["太原市",37.87,112.54],["大同市",40.09,113.29],["阳泉市",37.86,113.58],["长治市",36.2,113.11],["晋城市",35.49,112.85],["朔州市",39.34,112.43],["晋中市",37.69,112.74],["运城市",35.03,111.0],["忻州市",38.42,112.72],["临汾市",36.08,111.51],["吕梁市",37.52,111.14],["大連市",38.9,121.6],["鞍山市",41.11,122.99],["抚顺市",41.87,123.89],["本溪市",41.29,123.76],["丹东市",40.12,124.38],["营口市",40.67,122.23],["辽阳市",41.26,123.18],["盘锦市",41.12,122.06],["铁岭市",42.28,123.84],["朝阳市",41.58,120.45],["葫芦岛市",40.71,120.84],["长春市",43.88,125.32],["吉林市",43.85,126.56],["四平市",43.17,124.36],["辽源市",42.9,125.14],["通化市",41.73,125.95],["白山市",41.94,126.42],["松原市",45.14,124.81],["白城市",45.61,122.83],["滁州市",32.31,118.31],["渭南市",34.5,109.47],["衡陽市",26.9,112.59],["枣庄市",34.87,117.55],["岳陽市",29.36,113.12],["德州市",37.45,116.31],["济南市",36.67,116.98],["青岛市",36.12,120.4],["南昌市",28.68,115.89],["长沙市",28.2,112.97],["巴中市",31.86,106.76],["南宁市",22.82,108.32],["黄山市",29.71,118.32],["昆明市",25.04,102.71],["兰州市",36.06,103.83],["合肥市",31.86,117.28],["定西市",35.58,104.63],["洛陽市",34.66,112.42],["桂林市",25.27,110.28],["海口市",20.02,110.32],["貴陽市",26.58,106.71],["邵陽市",27.24,111.47],["张家界市",29.13,110.48],["张掖市",38.94,100.46],["昭通市",27.33,103.71],["中卫市",37.51,105.19],["周口市",33.63,114.64],["驻马店市",32.98,114.03],["株洲市",27.84,113.15],["淄博市",36.78,118.05],["丽江市",26.88,100.22],["齐齐哈尔市",47.34,123.95],["资阳市",30.13,104.64],["開封市",34.8,114.34],["北海市",21.47,109.1],["烟台市",37.46,121.45],["銀川市",38.48,106.22],["湘潭市",27.84,112.92],["九江市",29.7,116.0],["牡丹江市",44.59,129.6],["泰安市",36.2,117.08],["潍坊市",36.72,119.1],["武威市",37.93,102.63],["三沙市",16.83,112.34],["永州市",26.45,111.6],["大庆市",46.6,125.01],["三亞市",18.25,109.5],["安陽市",36.1,114.35],["菏泽市",35.23,115.43],["双鸭山市",46.64,131.15],["伊春市",47.72,128.89],["七台河市",45.77,131.01],["鹤岗市",47.31,130.28],["黑河市",50.25,127.49],["绥化市",46.64,126.98],["芜湖市",31.33,118.36],["蚌埠市",32.94,117.35],["淮南市",32.48,117.02],["马鞍山市",31.69,118.51],["淮北市",33.96,116.79],["铜陵市",30.95,117.81],["安庆市",30.5,117.03],["阜阳市",32.9,115.8],["宿州市",33.63,116.97],["六安市",31.75,116.51],["亳州市",33.86,115.77],["池州市",30.66,117.48],["宣城市",30.95,118.75],["萍乡市",27.63,113.85],["新余市",27.8,114.92],["鹰潭市",28.23,117.0],["赣州市",25.83,114.93],["吉安市",27.12,114.98],["宜春市",27.8,114.38],["抚州市",27.98,116.36],["上饶市",28.44,117.96],["东营市",37.45,118.47],["济宁市",35.4,116.57],["威海市",37.5,122.1],["日照市",35.4,119.53],["临沂市",35.1,118.35],["聊城市",36.45,115.98],["滨州市",37.38,118.01],["平顶山市",33.73,113.3],["鹤壁市",35.75,114.29],["新乡市",35.3,113.89],["焦作市",35.23,113.23],["濮阳市",35.76,115.03],["许昌市",34.02,113.82],["漯河市",33.58,114.01],["三門峽市",34.77,111.19],["南阳市",33.0,112.53],["商丘市",34.43,115.65],["信阳市",32.13,114.07],["常德市",29.04,111.68],["益阳市",28.58,112.33],["郴州市",25.8,113.03],["怀化市",27.55,109.96],["娄底市",27.73,111.99],["攀枝花市",26.58,101.71],["泸州市",28.89,105.44],["德阳市",31.13,104.39],["绵阳市",31.47,104.74],["广元市",32.44,105.84],["遂宁市",30.51,105.57],["内江市",29.59,105.06],["乐山市",29.59,103.76],["南充市",30.8,106.08],["眉山市",30.06,103.84],["宜宾市",28.76,104.64],["广安市",30.47,106.63],["达州市",31.22,107.49],["雅安市",29.99,103.0],["六盤水市",26.59,104.83],["安顺市",26.25,105.93],["铜仁市",27.72,109.19],["毕节市",27.3,105.29],["曲靖市",25.51,103.8],["玉溪市",24.35,102.54],["保山市",25.12,99.17],["普洱市",22.78,100.97],["临沧市",23.89,100.09],["咸陽市",34.33,108.71],["铜川市",34.91,108.94],["宝鸡市",34.36,107.18],["延安市",36.6,109.49],["汉中市",33.08,107.03],["榆林市",38.27,109.74],["安康市",32.69,109.02],["商洛市",33.87,109.92],["陇南市",33.53,105.35],["嘉峪關市",39.81,98.29],["金昌市",38.52,102.19],["白银市",36.54,104.18],["天水市",34.58,105.73],["酒泉市",39.74,98.5],["庆阳市",35.73,107.64],["平凉市",35.54,106.68],["呼和浩特市",40.82,111.66],["包头市",40.66,109.83],["乌海市",39.68,106.82],["赤峰市",42.26,118.88],["通辽市",43.62,122.26],["鄂尔多斯市",39.81,110.0],["呼伦贝尔市",49.22,119.75],["巴彦淖尔市",40.76,107.41],["乌兰察布市",40.99,113.12],["梧州市",23.48,111.32],["防城港市",21.6,108.3],["钦州市",21.95,108.62],["贵港市",23.11,109.59],["玉林市",22.63,110.15],["百色市",23.9,106.62],["贺州市",24.42,111.55],["河池市",24.69,108.08],["来宾市",23.73,109.23],["崇左市",22.42,107.37],["石嘴山市",39.01,106.37],["吴忠市",37.99,106.19],["固原市",36.01,106.28],["克拉玛依市",45.59,84.87],["山南市",28.56,92.56],["吐鲁番市",42.95,89.18],["海东市",36.5,102.1],["哈密市",42.83,93.52],["昌都市",31.14,97.18],["那曲市",31.48,92.06],["林芝市",29.66,94.36],["儋州市",19.5,109.58],["日喀则市",29.25,88.88],["Duhok",36.87,43.0],["Az Zarqa",32.07,36.1],["Olinda",-8.0,-34.85],["Tarsus",36.92,34.88],["Aba",5.1,7.35],["Salerno",40.68,14.77],["Kitakyūshū",33.87,130.82],["Hamamatsu",34.72,137.73],["Songnam",37.44,127.14],["Goyang",37.65,126.84],["Hartford",41.77,-72.68],["Kelang",3.02,101.55],["Querétaro",20.63,-100.38],["Nice",43.72,7.26],["Irbil",36.18,44.01],["Louisville",38.23,-85.75],["Charlotte",35.21,-80.83],["Hue",16.47,107.58],["Joinville",-26.32,-48.84],["João Pessoa",-7.1,-34.88],["Antwerpen",51.22,4.41],["Bacolod",10.63,122.98],["Bogor",-6.57,106.75],["Qom",34.65,50.95],["Natal",-6.98,-60.27],["Chandigarh",30.72,76.78],["Gwalior",26.23,78.18],["Albuquerque",35.1,-106.64],["Tulsa",36.12,-95.93],["Jacksonville",30.33,-81.67],["Richmond",37.55,-77.45],["Odessa",46.49,30.71],["Donetsk",48.0,37.83],["Konya",37.88,32.47],["General Santos",6.11,125.17],["San Luis Potosí",22.17,-101.0],["Maiduguri",11.85,13.16],["Ogbomosho",8.13,4.24],["Naha",26.21,127.67],["Thiruvananthapuram",8.5,76.95],["Guwahati",26.16,91.77],["Ahvaz",31.28,48.72],["Jodhpur",26.29,73.01],["Tiruchirappalli",10.81,78.69],["Teresina",-5.09,-42.78],["Kozhikode",11.25,75.77],["Salt Lake City",40.78,-111.93],["Volgograd",48.71,44.5],["Krasnoyarsk",56.02,92.86],["Mérida",20.97,-89.62],["Perm",58.0,56.25],["Mendoza",-32.88,-68.82],["Arlington",32.68,-97.02],["Stamford",41.05,-73.54],["Cheongju",36.64,127.5],["Ansan",37.35,126.86],["Braga",41.55,-8.42],["Wuppertal",51.25,7.17],["Okayama",34.67,133.92],["Nova Iguaçu",-22.74,-43.47],["Duque de Caxias",-22.77,-43.31],["São José dos Campos",-23.2,-45.88],["Liège",50.63,5.58],["New Haven",41.33,-72.9],["Lowell",42.63,-71.32],["Nottingham",52.97,-1.17],["Moshi",-3.34,37.34],["Basel",47.58,7.59],["Butterworth",5.42,100.4],["Jeonju",35.83,127.14],["Oyo",7.85,3.93],["Bandar Lampung",-5.45,105.3],["Hanover",52.37,9.72],["Saarbrücken",49.25,6.97],["Kumamoto",32.8,130.7],["As Sulaymaniyah",35.56,45.43],["Jhansi",25.45,78.56],["Bareilly",28.35,79.42],["Dehra Dun",30.32,78.05],["Novo Hamburgo",-29.71,-51.14],["Bucheon",37.5,126.78],["彰化",24.07,120.51],["新竹",24.82,120.98],["Tacoma",47.21,-122.52],["St. Petersburg",27.77,-82.68],["Dayton",39.75,-84.2],["Zaporizhzhya",47.86,35.17],["Fargona",40.39,71.78],["Namangan",41.0,71.67],["Newcastle",55.0,-1.6],["Liverpool",53.42,-2.92],["Cardiff",51.5,-3.23],["Trabzon",40.98,39.72],["Callao",-12.07,-77.13],["Johor Bahru",1.48,103.73],["Saltillo",25.42,-101.01],["Aguascalientes",21.88,-102.29],["Cuernavaca",18.92,-99.24],["Hamhung",39.91,127.54],["Denpasar",-8.65,115.22],["Cúcuta",7.92,-72.52],["Bremen",53.08,8.8],["Nürnberg",49.45,11.08],["Bhiwandi",19.35,73.13],["Amravati",20.95,77.77],["Toulouse",43.62,1.45],["Albany",42.67,-73.82],["Al Hudaydah",14.8,42.95],["Qui Nhon",13.78,109.18],["Hamilton",43.25,-79.83],["Antalya",36.89,30.7],["Pietermaritzburg",-29.61,30.39],["Tangier",35.75,-5.83],["Agadir",30.44,-9.62],["Naga",13.62,123.18],["Ilorin",8.49,4.55],["Zaria",11.08,7.71],["Jos",9.93,8.89],["Łódź",51.78,19.45],["Pekanbaru",0.57,101.42],["Malacca",2.21,102.25],["Kermanshah",34.38,47.06],["Rochester",43.17,-77.62],["Jammu",32.71,74.84],["Jullundur",31.34,75.57],["Moradabad",28.84,78.75],["Aligarh",27.89,78.06],["St.  Paul",44.94,-93.08],["Tucson",32.21,-110.89],["El Paso",31.78,-106.51],["Taizz",13.61,44.04],["Lviv",49.83,24.03],["Arequipa",-16.42,-71.53],["Bilbao",43.25,-2.93],["Quetta",30.22,67.02],["Voronezh",51.73,39.27],["Saratov",51.58,46.03],["Zamboanga",6.92,122.08],["Mexicali",32.65,-115.48],["Culiacán",24.83,-107.38],["Warri",5.52,5.76],["Gdańsk",54.36,18.64],["Kraków",50.06,19.96],["Bandar Lampung",-5.43,105.27],["Malang",-7.98,112.61],["Kananga",-5.89,22.4],["Hubballi",15.36,75.12],["Mangaluru",12.9,74.85],["Mysuru",12.31,76.66],["Kolhapur",16.7,74.22],["Bordeaux",44.85,-0.6],["Basra",30.52,47.81],["Kota",25.18,75.83],["Raipur",21.24,81.63],["Salem",11.67,78.18],["Cuiabá",-15.57,-56.09],["Tucumán",-26.81,-65.22],["Rajshahi",24.38,88.6],["Bhubaneswar",20.27,85.83],["Omaha",41.24,-96.01],["Oklahoma City",35.47,-97.52],["Nashville",36.17,-86.78],["Ciudad Guayana",8.37,-62.62],["Samarkand",39.67,66.94],["Trujillo",-8.12,-79.02],["Marrakesh",31.63,-8.0],["Cebu",10.32,123.9],["Chihuahua",28.65,-106.09],["Tampico",22.3,-97.87],["Acapulco",16.85,-99.92],["Sokoto",13.06,5.24],["Valencia",39.49,-0.4],["Padang",-0.96,100.36],["Palermo",38.13,13.35],["Mombasa",-4.04,39.69],["Cartagena",10.4,-75.52],["Valparaíso",-33.05,-71.62],["Concepción",-36.83,-73.05],["Thessaloniki",40.7,22.88],["Campo Grande",-20.45,-54.62],["Kandahar",31.61,65.69],["Oran",35.71,-0.62],["檀香山",21.31,-157.86],["New Orleans",30.0,-90.04],["San Mateo",37.56,-122.31],["Aurora",39.7,-104.81],["Pasadena",29.66,-95.15],["Joliet",41.53,-88.11],["Kryvyy Rih",47.93,33.34],["Icel",36.8,34.62],["Southend-on-Sea",51.55,0.72],["At Taif",21.26,40.38],["Al Hillah",23.49,46.76],["Bytom",50.35,18.91],["Irbid",32.55,35.85],["Soledad",10.92,-74.77],["Dortmund",51.53,7.45],["Utsunomiya",36.55,139.87],["Hachiōji",35.66,139.33],["Urmia",37.53,45.0],["Ajmer",26.45,74.64],["Canoas",-29.92,-51.18],["São José dos Pinhais",-25.57,-49.18],["Santo André",-23.65,-46.53],["Jaboatao",-8.11,-35.02],["Stockton",37.96,-121.29],["Oceanside",33.22,-117.33],["Gary",41.58,-87.33],["Covington",39.08,-84.51],["Akron",41.07,-81.52],["巴塞罗那",10.13,-64.72],["Diyarbakır",37.92,40.23],["Utrecht",52.1,5.12],["Bannu",32.99,70.6],["Meknes",33.9,-5.56],["Tolyatti",53.48,49.53],["Morelia",19.73,-101.19],["Abeokuta",7.16,3.35],["Wrocław",51.11,17.03],["Poznań",52.41,16.9],["Binjai",3.62,98.5],["Pereira",4.81,-75.68],["Ismaïlia",30.59,32.26],["El Mansura",31.05,31.38],["Sohag",26.55,31.7],["Bonn",50.72,7.08],["Wiesbaden",50.08,8.25],["Shizuoka",34.99,138.39],["Raurkela",22.23,84.83],["Shivamogga",13.93,75.56],["Sangli",16.86,74.58],["Malegaon",20.56,74.53],["Bikaner",28.03,73.33],["Tiruppur",11.08,77.33],["Al Hillah",32.47,44.42],["La Plata",-34.91,-57.96],["Jalalabad",34.44,70.44],["Vinh",18.7,105.68],["San Pedro Sula",15.5,-88.03],["Chiclayo",-6.76,-79.84],["Hofuf",25.35,49.59],["Chongjin",41.78,129.79],["Niigata",37.92,139.04],["Chandrapur",19.97,79.3],["Kerman",30.3,57.08],["Gorakhpur",26.75,83.38],["Sarasota",27.34,-82.53],["Biên Hòa",10.97,106.83],["Kayseri",38.73,35.49],["Izhevsk",56.85,53.23],["Zaragoza",41.65,-0.89],["Yogyakarta",-7.78,110.38],["Palu",-0.91,119.83],["Genoa",44.41,8.93],["Ipoh",4.6,101.06],["Samarinda",-0.5,117.15],["Pontianak",-0.03,109.32],["Nellore",14.44,79.99],["Belagavi",15.87,74.51],["Rasht",37.3,49.63],["Zahedan",29.5,60.83],["Aracaju",-10.9,-37.12],["澳门",22.2,113.55],["Fresno",36.75,-119.77],["Knoxville",35.97,-83.92],["Syracuse",43.05,-76.15],["Andijan",40.79,72.34],["Samsun",41.28,36.34],["Yaroslavl",57.62,39.87],["Krasnodar",45.02,39.0],["Ulyanovsk",54.33,48.41],["Khabarovsk",48.45,135.12],["Hermosillo",29.1,-110.95],["Catania",37.5,15.08],["Kuching",1.53,110.33],["Bur Said",31.26,32.29],["Kisangani",0.52,25.22],["Dresden",51.05,13.75],["Nagano",36.65,138.17],["Blantyre",-15.79,34.99],["Quetzaltenango",14.83,-91.52],["Cuttack",20.47,85.89],["Nanded",19.17,77.3],["Kirkuk",35.47,44.39],["Najaf",32.0,44.34],["Pointe-Noire",-4.77,11.88],["Bouaké",7.69,-5.03],["Uberlândia",-18.9,-48.28],["Sorocaba",-23.49,-47.47],["Constantine",36.36,6.6],["Bulawayo",-20.17,28.58],["Barnaul",53.35,83.75],["Irkutsk",52.32,104.25],["符拉迪沃斯托克",43.13,131.91],["Veracruz",19.18,-96.16],["Enugu",6.45,7.5],["Bandjarmasin",-3.33,114.58],["Luxor",25.7,32.65],["Kikwit",-5.03,18.85],["Winnipeg",49.88,-97.17],["Québec",46.84,-71.25],["Uyo",5.01,7.85],["桃园",24.99,121.31],["Glendale",33.58,-112.2],["Kansas City",39.11,-94.63],["Puerto la Cruz",10.17,-64.68],["Latakia",35.54,35.78],["Mykolayiv",46.97,31.98],["Bristol",51.45,-2.58],["Bradford",53.8,-1.75],["San Lorenzo",-25.34,-57.52],["Tlaxcala",19.32,-98.23],["Ōtsu",35.01,135.87],["Hisar",29.17,75.73],["Viña del Mar",-33.03,-71.54],["Jundiaí",-23.2,-46.88],["基隆",25.13,121.73],["Grand Rapids",42.96,-85.67],["Málaga",36.72,-4.42],["Brighton",50.83,-0.17],["Sargodha",32.09,72.67],["Kenitra",34.27,-6.58],["Matola",-25.97,32.46],["Mazatlán",29.02,-110.13],["Awka",6.21,7.07],["Gliwice",50.33,18.67],["Bukittinggi",-0.3,100.36],["Bari",41.11,16.87],["Pasuruan",-7.63,112.9],["Damanhûr",31.05,30.47],["Leipzig",51.34,12.41],["Tsu",34.72,136.52],["Rouen",49.43,1.08],["Karbala",32.61,44.02],["Arak",34.08,49.7],["Siliguri",26.72,88.46],["Bilaspur",22.09,82.16],["Ujjain",23.19,75.79],["Tirunelveli",8.73,77.69],["Bhavnagar",21.78,72.13],["Blida",36.42,2.83],["嘉义",23.48,120.44],["屏东",22.68,120.48],["Thái Nguyên",21.6,105.83],["Edinburgh",55.95,-3.22],["Bahawalpur",29.39,71.67],["Makhachkala",42.98,47.5],["Bello",6.33,-75.57],["Kagoshima",31.59,130.56],["Matsuyama",33.85,132.77],["Kanazawa",36.56,136.64],["Harrisburg",40.27,-76.88],["Eskişehir",39.79,30.53],["Lipetsk",52.62,39.64],["Göteborg",57.75,12.0],["Kota Baharu",6.12,102.23],["Kota Kinabalu",5.98,116.11],["El Minya",28.09,30.75],["Guntur",16.33,80.45],["Davangere",14.47,75.92],["Ṭarābulus",34.42,35.87],["Londrina",-23.3,-51.18],["温哥华",45.63,-122.64],["Tabuk",28.38,36.55],["Penza",53.18,45.0],["Ryazan",54.62,39.72],["Astrakhan",46.35,48.05],["Orenburg",51.78,55.11],["Tyumen",57.14,65.53],["Novokuznetsk",53.75,87.11],["Matamoros",25.88,-97.5],["Oaxaca",17.08,-96.67],["Banda Aceh",5.55,95.32],["Surakarta",-7.56,110.83],["Santiago de Cuba",20.03,-75.82],["Suez",30.0,32.55],["Akola",20.71,77.01],["Hamadan",34.8,48.52],["Salta",-24.78,-65.42],["Ribeirão Preto",-21.17,-47.83],["Annaba",36.92,7.76],["Gold Coast",-28.08,153.45],["Gaza City",31.53,34.45],["Beira",-19.82,34.87],["Tomsk",56.49,84.98],["Cancún",21.17,-86.83],["Mar del Plata",-38.0,-57.58],["Newcastle",-32.85,151.82]]

def nearest_city(lat, lng):
    best, bd = None, 1e9
    for name, clat, clng in CITIES:
        d = (clat - lat) ** 2 + (clng - lng) ** 2
        if d < bd:
            bd, best = d, name
    return best if bd < 1.44 else None  # 约 130km 内才认，与 App 一致

def stats_for_data(data):
    """好友排行榜统计：点亮面积(约)/城市数/打卡数/照片数。只汇总，不返回轨迹与照片。"""
    data = data or {}
    recs = [r for r in (data.get("records") or [])
            if isinstance(r, dict) and r.get("lat") is not None and r.get("lng") is not None]
    track = [p for p in (data.get("track") or [])
             if isinstance(p, (list, tuple)) and len(p) >= 3]
    cells, lat_sum = {}, 0.0
    def add(lat, lng):
        nonlocal lat_sum
        k = (round(lat / 0.0009), round(lng / 0.0009))
        if k not in cells:
            cells[k] = 1
            lat_sum += lat
    for p in track:
        try: add(float(p[0]), float(p[1]))
        except Exception: pass
    photos = 0
    city_set = set()
    for r in recs:
        try:
            lat, lng = float(r["lat"]), float(r["lng"])
        except Exception:
            continue
        add(lat, lng)
        photos += len(r.get("photos") or ([r["photo"]] if r.get("photo") else []))
        c = nearest_city(lat, lng)
        if c: city_set.add(c)
    n = len(cells)
    area = n * 100 * 100 * max(0.2, math.cos(math.radians(lat_sum / n))) if n else 0
    return {"areaM2": round(area), "cities": len(city_set),
            "records": len(recs), "photos": photos, "trackPoints": len(track)}


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def reply(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "Content-Type, Authorization")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.end_headers()
        self.wfile.write(body)

    def do_OPTIONS(self):
        self.reply(200, {})

    def body_json(self):
        n = int(self.headers.get("Content-Length") or 0)
        if n > MAX_BODY:
            raise ValueError("too_large")
        return json.loads(self.rfile.read(n) or b"{}")

    def auth_email(self):
        h = self.headers.get("Authorization") or ""
        if not h.startswith("Bearer "):
            return None
        c = db()
        row = c.execute("SELECT email, exp FROM tokens WHERE hash=?",
                        (sha(h[7:].strip()),)).fetchone()
        c.close()
        if not row or row[1] < time.time():
            return None
        return row[0]

    def route(self):
        p = self.path.split("?")[0]
        return p[4:] if p.startswith("/api") else p  # Funnel 路径 /api 前缀兼容

    def do_GET(self):
        p = self.route()
        if p in ("/health", "/"):
            return self.reply(200, {"ok": True, "service": "footprint-account",
                                    "mailConfigured": bool((cfg().get("smtp") or {}).get("host"))})
        if p == "/me":
            email = self.auth_email()
            return self.reply(200 if email else 401, {"email": email} if email else {"error": "unauthorized"})
        if p == "/sync/pull":
            email = self.auth_email()
            if not email:
                return self.reply(401, {"error": "unauthorized"})
            c = db()
            row = c.execute("SELECT version, data, updated FROM sync WHERE email=?", (email,)).fetchone()
            c.close()
            if not row:
                return self.reply(200, {"version": 0, "data": None})
            return self.reply(200, {"version": row[0], "data": json.loads(row[1]), "updated": row[2]})
        if p == "/friends/list":
            email = self.auth_email()
            if not email:
                return self.reply(401, {"error": "unauthorized"})
            c = db()
            friends = [r[0] for r in c.execute(
                "SELECT b FROM friends WHERE a=? ORDER BY ts", (email,))]
            incoming = [r[0] for r in c.execute(
                "SELECT from_email FROM friend_req WHERE to_email=? ORDER BY ts", (email,))]
            outgoing = [r[0] for r in c.execute(
                "SELECT to_email FROM friend_req WHERE from_email=? ORDER BY ts", (email,))]
            row = c.execute("SELECT share FROM settings WHERE email=?", (email,)).fetchone()
            c.close()
            return self.reply(200, {"friends": friends, "incoming": incoming,
                                    "outgoing": outgoing,
                                    "shareWithFriends": bool(row[0]) if row else True})
        if p == "/friends/rank":
            # 好友排行榜：只汇总自己+好友；关掉分享的好友不出现（与 feed 同一隐私规则）
            email = self.auth_email()
            if not email:
                return self.reply(401, {"error": "unauthorized"})
            c = db()
            friends = [r[0] for r in c.execute("SELECT b FROM friends WHERE a=?", (email,))]
            rows = []
            for who in [email] + friends:
                if who != email:
                    s = c.execute("SELECT share FROM settings WHERE email=?", (who,)).fetchone()
                    if s and not s[0]:
                        continue
                row = c.execute("SELECT data FROM sync WHERE email=?", (who,)).fetchone()
                try:
                    data = json.loads(row[0]) if row else {}
                except Exception:
                    data = {}
                st = stats_for_data(data)
                st["email"] = who
                st["me"] = who == email
                rows.append(st)
            c.close()
            rows.sort(key=lambda x: x["areaM2"], reverse=True)
            return self.reply(200, {"rows": rows})
        if p == "/friends/feed":
            # 仅好友可见：只返回已互加好友且对方开启分享的打卡记录（含照片），不含轨迹
            email = self.auth_email()
            if not email:
                return self.reply(401, {"error": "unauthorized"})
            c = db()
            friends = [r[0] for r in c.execute("SELECT b FROM friends WHERE a=?", (email,))]
            out = []
            for f in friends:
                s = c.execute("SELECT share FROM settings WHERE email=?", (f,)).fetchone()
                if s and not s[0]:
                    continue
                row = c.execute("SELECT data FROM sync WHERE email=?", (f,)).fetchone()
                if not row:
                    continue
                try:
                    recs = json.loads(row[0]).get("records") or []
                except Exception:
                    recs = []
                for r in recs:
                    if isinstance(r, dict) and r.get("lat") is not None:
                        out.append({"owner": f, "record": r})
            c.close()
            out.sort(key=lambda x: x["record"].get("ts") or 0, reverse=True)
            return self.reply(200, {"items": out[:500]})
        return self.reply(404, {"error": "not_found"})

    def do_POST(self):
        p = self.route()
        try:
            j = self.body_json()
        except Exception:
            return self.reply(400, {"error": "bad_json"})
        now = int(time.time())
        if p == "/code":
            email = str(j.get("email", "")).strip().lower()
            if not EMAIL_RE.match(email):
                return self.reply(400, {"error": "bad_email"})
            ip = self.headers.get("X-Forwarded-For", self.client_address[0]).split(",")[0].strip()
            c = db()
            c.execute("DELETE FROM ip_hits WHERE ts<?", (now - 3600,))
            if c.execute("SELECT COUNT(*) FROM ip_hits WHERE ip=?", (ip,)).fetchone()[0] >= 20:
                c.close(); return self.reply(429, {"error": "too_many", "msg": "请求太频繁，稍后再试"})
            row = c.execute("SELECT last_sent, sent_count, window_start FROM codes WHERE email=?",
                            (email,)).fetchone()
            if row:
                if now - row[0] < 60:
                    c.close(); return self.reply(429, {"error": "too_fast", "msg": "验证码刚发过，1 分钟后再试"})
                if now - row[2] < 3600 and row[1] >= 5:
                    c.close(); return self.reply(429, {"error": "too_many", "msg": "这个邮箱一小时内发太多次了，稍后再试"})
            code = "%06d" % secrets.randbelow(1000000)
            ok, err = send_code_email(email, code)
            if not ok:
                c.close()
                if err == "mail_not_configured":
                    return self.reply(503, {"error": err, "msg": "服务器发信还没配置好，暂时不能邮箱登录，本地记录不受影响"})
                return self.reply(502, {"error": err, "msg": "验证码邮件没发出去，检查邮箱地址或稍后再试"})
            cnt = (row[1] + 1) if row and now - row[2] < 3600 else 1
            win = row[2] if row and now - row[2] < 3600 else now
            c.execute("INSERT OR REPLACE INTO codes VALUES(?,?,?,?,?,?,?)",
                      (email, sha(email + ":" + code), now + CODE_TTL, 0, now, cnt, win))
            c.execute("INSERT INTO ip_hits VALUES(?,?)", (ip, now))
            c.commit(); c.close()
            return self.reply(200, {"ok": True, "msg": "验证码已发送，10 分钟内有效"})
        if p == "/login":
            email = str(j.get("email", "")).strip().lower()
            code = str(j.get("code", "")).strip()
            c = db()
            row = c.execute("SELECT hash, exp, attempts FROM codes WHERE email=?", (email,)).fetchone()
            if not row or row[1] < now:
                c.close(); return self.reply(400, {"error": "code_expired", "msg": "验证码过期了，重新获取"})
            if row[2] >= 5:
                c.close(); return self.reply(429, {"error": "too_many_attempts", "msg": "输错太多次，重新获取验证码"})
            if not hmac.compare_digest(row[0], sha(email + ":" + code)):
                c.execute("UPDATE codes SET attempts=attempts+1 WHERE email=?", (email,))
                c.commit(); c.close()
                return self.reply(400, {"error": "bad_code", "msg": "验证码不对，再检查一下"})
            c.execute("DELETE FROM codes WHERE email=?", (email,))
            c.execute("INSERT OR IGNORE INTO users VALUES(?,?)", (email, now))
            token = secrets.token_urlsafe(32)
            c.execute("INSERT INTO tokens VALUES(?,?,?)", (sha(token), email, now + TOKEN_TTL))
            c.commit(); c.close()
            return self.reply(200, {"ok": True, "email": email, "token": token})
        if p == "/logout":
            h = self.headers.get("Authorization") or ""
            if h.startswith("Bearer "):
                c = db(); c.execute("DELETE FROM tokens WHERE hash=?", (sha(h[7:].strip()),))
                c.commit(); c.close()
            return self.reply(200, {"ok": True})
        if p == "/sync/push":
            email = self.auth_email()
            if not email:
                return self.reply(401, {"error": "unauthorized"})
            base = int(j.get("baseVersion") or 0)
            data = j.get("data")
            if not isinstance(data, dict):
                return self.reply(400, {"error": "bad_data"})
            c = db()
            row = c.execute("SELECT version, data FROM sync WHERE email=?", (email,)).fetchone()
            cur = row[0] if row else 0
            if base != cur:
                c.close()
                return self.reply(409, {"error": "version_conflict", "version": cur,
                                        "data": json.loads(row[1]) if row else None})
            c.execute("INSERT OR REPLACE INTO sync VALUES(?,?,?,?)",
                      (email, cur + 1, json.dumps(data, ensure_ascii=False), now))
            c.commit(); c.close()
            return self.reply(200, {"ok": True, "version": cur + 1})
        if p.startswith("/friends/") or p == "/settings":
            email = self.auth_email()
            if not email:
                return self.reply(401, {"error": "unauthorized"})
            target = str(j.get("email", "")).strip().lower()
            c = db()
            if p == "/settings":
                c.execute("INSERT OR REPLACE INTO settings VALUES(?,?)",
                          (email, 1 if j.get("shareWithFriends") else 0))
                c.commit(); c.close()
                return self.reply(200, {"ok": True})
            if not EMAIL_RE.match(target) or target == email:
                c.close(); return self.reply(400, {"error": "bad_email", "msg": "邮箱不对，或者不能加自己"})
            exists = c.execute("SELECT 1 FROM users WHERE email=?", (target,)).fetchone()
            if p == "/friends/search":
                is_friend = bool(c.execute("SELECT 1 FROM friends WHERE a=? AND b=?",
                                           (email, target)).fetchone())
                pending_out = bool(c.execute(
                    "SELECT 1 FROM friend_req WHERE from_email=? AND to_email=?",
                    (email, target)).fetchone())
                pending_in = bool(c.execute(
                    "SELECT 1 FROM friend_req WHERE from_email=? AND to_email=?",
                    (target, email)).fetchone())
                c.close()
                return self.reply(200, {"exists": bool(exists), "isFriend": is_friend,
                                        "pendingOut": pending_out, "pendingIn": pending_in})
            if p == "/friends/request":
                if not exists:
                    c.close(); return self.reply(404, {"error": "no_user", "msg": "这个邮箱还没注册足迹地图，让对方先登录一次"})
                if c.execute("SELECT 1 FROM friends WHERE a=? AND b=?", (email, target)).fetchone():
                    c.close(); return self.reply(200, {"ok": True, "msg": "已经是好友了"})
                # 对方已申请加我 -> 直接互加
                if c.execute("SELECT 1 FROM friend_req WHERE from_email=? AND to_email=?",
                             (target, email)).fetchone():
                    c.execute("DELETE FROM friend_req WHERE from_email=? AND to_email=?", (target, email))
                    c.execute("INSERT OR IGNORE INTO friends VALUES(?,?,?)", (email, target, now))
                    c.execute("INSERT OR IGNORE INTO friends VALUES(?,?,?)", (target, email, now))
                    c.commit(); c.close()
                    return self.reply(200, {"ok": True, "msg": "对方也申请了你，已互加好友"})
                recent = c.execute("SELECT COUNT(*) FROM friend_req WHERE from_email=? AND ts>?",
                                   (email, now - 3600)).fetchone()[0]
                if recent >= 20:
                    c.close(); return self.reply(429, {"error": "too_many", "msg": "申请发太多了，稍后再试"})
                c.execute("INSERT OR IGNORE INTO friend_req VALUES(?,?,?)", (email, target, now))
                c.commit(); c.close()
                return self.reply(200, {"ok": True, "msg": "申请已发送，等对方同意"})
            if p == "/friends/respond":
                req = c.execute("SELECT 1 FROM friend_req WHERE from_email=? AND to_email=?",
                                (target, email)).fetchone()
                if not req:
                    c.close(); return self.reply(404, {"error": "no_request", "msg": "没有这条申请"})
                c.execute("DELETE FROM friend_req WHERE from_email=? AND to_email=?", (target, email))
                if j.get("accept"):
                    c.execute("INSERT OR IGNORE INTO friends VALUES(?,?,?)", (email, target, now))
                    c.execute("INSERT OR IGNORE INTO friends VALUES(?,?,?)", (target, email, now))
                c.commit(); c.close()
                return self.reply(200, {"ok": True, "msg": "已成为好友" if j.get("accept") else "已拒绝"})
            if p == "/friends/remove":
                c.execute("DELETE FROM friends WHERE (a=? AND b=?) OR (a=? AND b=?)",
                          (email, target, target, email))
                c.execute("DELETE FROM friend_req WHERE (from_email=? AND to_email=?) OR (from_email=? AND to_email=?)",
                          (email, target, target, email))
                c.commit(); c.close()
                return self.reply(200, {"ok": True, "msg": "已删除好友"})
            c.close()
            return self.reply(404, {"error": "not_found"})
        return self.reply(404, {"error": "not_found"})

if __name__ == "__main__":
    db().close()
    print(f"footprint-account on {HOST}:{PORT}", flush=True)
    ThreadingHTTPServer((HOST, PORT), H).serve_forever()
