import axios, { AxiosError, type AxiosRequestConfig } from 'axios'

/** 后端统一响应结构（Result：code / msg / data；兼容旧字段 message） */
interface ApiResult<T> {
  code: number
  msg?: string
  message?: string
  data: T
}

/** 带业务错误码的异常，便于页面做差异化提示 */
export class ApiError extends Error {
  readonly code: number

  constructor(message: string, code: number) {
    super(message)
    this.name = 'ApiError'
    this.code = code
  }
}

const client = axios.create({
  baseURL: '/api',
  timeout: 15_000,
})

client.interceptors.request.use((config) => {
  const token = localStorage.getItem('qj.token')
  if (token) config.headers.set('Authorization', `Bearer ${token}`)
  return config
})

client.interceptors.response.use(
  (response) => response,
  (error: AxiosError<ApiResult<unknown>>) => {
    const body = error.response?.data
    if (body && typeof body.code === 'number' && body.code !== 0) {
      return Promise.reject(new ApiError(body.msg ?? body.message ?? '请求失败', body.code))
    }
    if (error.code === 'ECONNABORTED') {
      return Promise.reject(new ApiError('请求超时，请检查后端服务是否已启动', -1))
    }
    return Promise.reject(new ApiError(error.message || '网络异常', -1))
  },
)

/** 统一解包：只把 data 交给调用方 */
export async function request<T>(config: AxiosRequestConfig): Promise<T> {
  const response = await client.request<ApiResult<T>>(config)
  const body = response.data
  if (body.code !== 0) {
    throw new ApiError(body.msg ?? body.message ?? '请求失败', body.code)
  }
  return body.data
}

export default client