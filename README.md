# 小众点评 · xz-dianping

本地生活信息服务平台：商家在线发布店铺与优惠券信息，消费者可按分类、位置检索商户，抢购优惠券，并通过探店笔记分享消费体验。后端基于 Spring Boot 提供 REST 接口，前端为独立静态页面，前后端分离部署。

技术重点是把 Redis 的八种典型用法落在同一套业务里：缓存、分布式锁、秒杀、GEO、ZSet、Set、BitMap、HyperLogLog。

## 一、项目定位

单体 Spring Boot 应用，业务只是载体，重点是 **Redis 各场景从朴素实现到生产可用的演进过程**（见 [实现演进](#七实现演进)）。

## 二、核心功能

| 模块 | 功能 | Redis 用法 |
|---|---|---|
| 登录鉴权 | 手机号 + 验证码，Token 存 Redis，请求自动续期 | Hash + TTL |
| 店铺 | 详情 / 分类分页 / 名称搜索 | 缓存 + 穿透、击穿、雪崩方案 |
| 探店笔记 | 发布、详情、点赞、热门分页 | ZSet（score = 时间戳） |
| 关注 | 关注 / 取关 / 共同关注 / 关注流 | Set 交集、ZSet 收件箱 |
| 附近商铺 | 按经纬度查周边并按距离排序 | GEO |
| 秒杀 | 一人一单、库存扣减、异步落库 | Lua 原子校验 + Stream 队列 |
| 签到 | 按月签到、连续天数统计 | BitMap |
| UV 统计 | 按天统计去重访客 | HyperLogLog |
| 分布式锁 | 三种实现可切换 | SETNX → Lua 校验 → Redisson |

## 三、目录结构

```text
xz-dianping
├── .gitattributes
├── .gitignore
├── pom.xml
├── README.md
└── src
    ├── main
    │   ├── java/com/hmdp
    │   │   ├── config/        # 拦截器、MyBatis-Plus、Redisson
    │   │   ├── controller/    # 9 个控制器，31 个接口
    │   │   ├── dto/ entity/ mapper/
    │   │   ├── service/impl/  # 业务实现，Redis 场景集中于此
    │   │   └── utils/         # CacheClient、锁、ID 生成器、常量
    │   └── resources
    │       ├── application.yaml              # 已脱敏
    │       ├── application-dev.yaml.example  # 本地配置模板
    │       ├── db/hmdp.sql
    │       ├── mapper/VoucherMapper.xml
    │       ├── seckill.lua                   # 库存校验 + 去重 + 投递消息
    │       └── unlock.lua                    # 校验标识后释放锁
    └── test/java/com/hmdp      # ID、BitMap、HyperLogLog、Redisson 验证
```

## 四、快速开始

环境：JDK 8、Maven 3.6+、MySQL 5.6+、Redis 5.0+（依赖 GEO 与 Stream）。

**1. 建库并导入**

脚本不含 `CREATE DATABASE`，需先建库：

```sql
CREATE DATABASE `hmdp` DEFAULT CHARACTER SET utf8mb4;
```

```bash
mysql -u root -p hmdp < src/main/resources/db/hmdp.sql
```

导入后得到 10 张表。店铺 GEO 数据需执行测试类 `HmDianPingApplicationTests#loadShopData()` 写入，否则「附近商铺」查不到。

**2. 配置**

二选一：

```bash
# 方式 A：环境变量
export MYSQL_USERNAME=root MYSQL_PASSWORD=你的密码
export REDIS_HOST=127.0.0.1

# 方式 B：本地配置文件（Windows / IDEA 推荐）
cp src/main/resources/application-dev.yaml.example src/main/resources/application-dev.yaml
# 填好账号密码后，启动加 --spring.profiles.active=dev
```

`application-dev.yaml` 已被 gitignore，不会误提交。全部变量见 [配置说明](#六配置说明)。

**3. 启动**

```bash
mvn clean package -DskipTests
java -jar target/xz-dianping-0.0.1-SNAPSHOT.jar
```

端口 8081。访问 `http://localhost:8081/shop-type/list` 有 JSON 返回即成功。

**4. 前端（可选）**

后端不含页面。静态页用 Nginx 托管，把 `/api` 反代到 8081，并同步修改页面 JS 的 `axios.defaults.baseURL`。

## 五、基本用法

验证码未接短信通道，只写 Redis 并用 `log.debug` 打印，从控制台取。

```bash
# 1) 发验证码
curl -X POST "http://localhost:8081/user/code?phone=13800138000"

# 2) 登录，返回 token
curl -X POST "http://localhost:8081/user/login" \
     -H "Content-Type: application/json" \
     -d '{"phone":"13800138000","code":"123456"}'

# 3) 带 token 调用需要登录的接口
curl "http://localhost:8081/user/me" -H "authorization: <token>"

# 4) 附近商铺
curl "http://localhost:8081/shop/of/type?typeId=1&current=1&x=120.149&y=30.317"

# 5) 秒杀下单
curl -X POST "http://localhost:8081/voucher-order/seckill/10" -H "authorization: <token>"
```

标 ★ 的接口需登录，其余公开：

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/user/code` | 发验证码，参数 `phone` |
| POST | `/user/login` | 登录，返回 token |
| POST ★ | `/user/logout` | 登出 |
| GET ★ | `/user/me` | 当前用户 |
| GET ★ | `/user/{id}` · `/user/info/{id}` | 用户信息 |
| POST ★ · GET ★ | `/user/sign` · `/user/sign/count` | 签到 / 连续天数 |
| GET | `/shop/{id}` | 店铺详情（走缓存） |
| POST · PUT | `/shop` | 新增 / 更新店铺 |
| GET | `/shop/of/type` | 分类分页，参数 `typeId`、`current`、`x`、`y` |
| GET | `/shop/of/name` | 名称搜索 |
| GET | `/shop-type/list` | 分类列表 |
| POST ★ | `/blog` | 发笔记 |
| GET | `/blog/{id}` · `/blog/hot` | 详情 / 热门 |
| PUT ★ | `/blog/like/{id}` | 点赞或取消 |
| GET | `/blog/likes/{id}` | 点赞 Top5 |
| GET ★ | `/blog/of/me` · `/blog/of/follow` | 我的 / 关注流（`lastId`、`offset`） |
| GET | `/blog/of/user` | 指定用户笔记 |
| PUT ★ | `/follow/{id}/{isFollow}` | 关注 / 取关 |
| GET ★ | `/follow/or/not/{id}` · `/follow/common/{id}` | 是否关注 / 共同关注 |
| GET | `/voucher/list/{shopId}` | 店铺券列表 |
| POST | `/voucher` · `/voucher/seckill` | 新增普通券 / 秒杀券 |
| POST ★ | `/voucher-order/seckill/{id}` | 秒杀下单 |
| POST ★ · GET ★ | `/upload/blog` · `/upload/blog/delete` | 传图 / 删图 |

统一返回：`{ "success": true, "errorMsg": null, "data": {}, "total": null }`

## 六、配置说明

敏感项全部 `${ENV:默认值}`，默认值指向本机且无口令，可直接公开。

| 变量 | 默认 | 说明 |
|---|---|---|
| `SERVER_PORT` | 8081 | 端口 |
| `MYSQL_HOST` / `MYSQL_PORT` / `MYSQL_DB` | 127.0.0.1 / 3306 / hmdp | 数据库 |
| `MYSQL_USERNAME` / `MYSQL_PASSWORD` | root / 空 | 数据库账号 |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_DATABASE` | 127.0.0.1 / 6379 / 0 | Redis |
| `REDIS_PASSWORD` | 默认注释 | 无密码时保持注释 |

图片落盘目录默认 `data/imgs/`，可用启动参数 `-Dhmdp.upload.dir=/path/to/imgs` 覆盖。

Redis Key 前缀集中在 `utils/RedisConstants.java`：

| Key | 结构 | 用途 |
|---|---|---|
| `login:code:{phone}` | String | 验证码，2 分钟 |
| `login:token:{token}` | Hash | 登录态，30 分钟续期 |
| `cache:shop:{id}` | String | 店铺缓存，30 分钟 |
| `lock:shop:{id}` | String | 缓存重建互斥锁 |
| `seckill:stock:{voucherId}` | String | 库存 |
| `seckill:order:{voucherId}` | Set | 已下单用户 |
| `blog:liked:{blogId}` | ZSet | 点赞关系 |
| `feed:{userId}` | ZSet | 关注流收件箱 |
| `shop:geo:{typeId}` | GEO | 店铺经纬度，按分类分桶 |
| `sign:{userId}:{yyyyMM}` | BitMap | 月度签到 |
| `stream.orders` | Stream | 秒杀订单队列 |

## 七、实现演进

上游仓库按阶段推进（34 次提交），可对照其提交历史逐个理解：

```text
01 Session 登录        → Redis 登录（Token + 双拦截器）
01 缓存方案            → 穿透 / 击穿 / 雪崩 + 工具类
02 秒杀减库存          → 朴素实现，暴露超卖
03 分布式锁 v1         → SETNX，暴露误删
03 分布式锁 v2         → Lua 校验后释放
03 分布式锁 v3         → Redisson
04 秒杀优化            → 预校验 → 阻塞队列 → Redis Stream
05 数据库 SQL
06 达人探店            → ZSet 点赞、滚动分页
07 好友关注            → Set 交集、Feed 收件箱
08 附近商铺            → GEO
09 UV 统计             → HyperLogLog
```

---

本项目仅供学习交流使用，请勿用于商业用途。

